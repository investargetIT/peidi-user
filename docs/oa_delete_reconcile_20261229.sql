-- =====================================================================
-- 存量 user.oa_delete 与 user_oa 状态对齐订正脚本（2026-12-29）
-- 规则：
--   1. 通过 user_site.oa_subcompany_id 对齐分部（21 上海哈宠 / site 12 均归入 site 3）
--   2. 仅处理 user_oa 同分部同名记录“全部离职”或“全部在职”的确定数据
--   3. 混合状态（27 人在职 / 123 人已离职）不自动处理，留人工核对
--   4. 两组数据实测 has_ding_cnt 均为 0，不影响钉钉用户和 Redis peidi:user:dingids
-- =====================================================================

-- ---------------------------------------------------------------------
-- 第 0 步：备份即将变更的 user 记录（强烈建议先执行）
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS user_bak_oa_fix_20261229 AS
SELECT
  u.*,
  NOW() AS bak_time
FROM user u
JOIN (
  SELECT
    o.lastname,
    CASE WHEN o.subcompanyid1 = '21' THEN 3 ELSE s.id END AS site_id,
    SUM(CASE WHEN o.status IN ('4', '5', '6', '7') THEN 1 ELSE 0 END) AS oa_left_cnt,
    SUM(CASE WHEN o.status NOT IN ('4', '5', '6', '7') OR o.status IS NULL THEN 1 ELSE 0 END) AS oa_active_cnt
  FROM user_oa o
  JOIN user_site s ON s.oa_subcompany_id = o.subcompanyid1
  GROUP BY o.lastname, site_id
) oa ON oa.lastname = u.username
    AND oa.site_id = CASE WHEN u.data_source = 12 THEN 3 ELSE u.data_source END
WHERE (
    ((u.oa_delete = 0 OR u.oa_delete IS NULL) AND oa.oa_active_cnt = 0 AND oa.oa_left_cnt > 0)
    OR
    (u.oa_delete = 1 AND oa.oa_left_cnt = 0 AND oa.oa_active_cnt > 0)
);

-- 核对备份行数（预期 93 + 989 = 1082 行）
SELECT COUNT(*) AS bak_rows FROM user_bak_oa_fix_20261229;


-- ---------------------------------------------------------------------
-- 第 1 步（预览）：OA 同分部全部离职，但 user.oa_delete = 0 的 93 人
--   分布：1 温州总部(65)、2 柬埔寨爵味(11)、5 越南德信(7)、7 越南巴啦啦(6)、
--         10 上海禾仕嘉(3)、16 温州贝家(1)
-- ---------------------------------------------------------------------
SELECT
  u.id, u.username, u.mobile, u.data_source, s.site_name, u.oa_delete,
  oa.oa_cnt, oa.statuses, oa.max_modified
FROM user u
JOIN user_site s ON s.id = u.data_source
JOIN (
  SELECT
    o.lastname,
    CASE WHEN o.subcompanyid1 = '21' THEN 3 ELSE s1.id END AS site_id,
    COUNT(*) AS oa_cnt,
    SUM(CASE WHEN o.status IN ('4', '5', '6', '7') THEN 1 ELSE 0 END) AS oa_left_cnt,
    SUM(CASE WHEN o.status NOT IN ('4', '5', '6', '7') OR o.status IS NULL THEN 1 ELSE 0 END) AS oa_active_cnt,
    GROUP_CONCAT(DISTINCT o.status ORDER BY o.status) AS statuses,
    MAX(o.modified) AS max_modified
  FROM user_oa o
  JOIN user_site s1 ON s1.oa_subcompany_id = o.subcompanyid1
  GROUP BY o.lastname, site_id
) oa ON oa.lastname = u.username
    AND oa.site_id = CASE WHEN u.data_source = 12 THEN 3 ELSE u.data_source END
WHERE (u.oa_delete = 0 OR u.oa_delete IS NULL)
  AND oa.oa_active_cnt = 0
  AND oa.oa_left_cnt > 0
ORDER BY u.data_source, oa.max_modified DESC;

-- 第 1 步（执行）：标记 93 人为离职（oa_delete = 1）
START TRANSACTION;

UPDATE user u
JOIN (
  SELECT
    o.lastname,
    CASE WHEN o.subcompanyid1 = '21' THEN 3 ELSE s1.id END AS site_id,
    SUM(CASE WHEN o.status IN ('4', '5', '6', '7') THEN 1 ELSE 0 END) AS oa_left_cnt,
    SUM(CASE WHEN o.status NOT IN ('4', '5', '6', '7') OR o.status IS NULL THEN 1 ELSE 0 END) AS oa_active_cnt
  FROM user_oa o
  JOIN user_site s1 ON s1.oa_subcompany_id = o.subcompanyid1
  GROUP BY o.lastname, site_id
) oa ON oa.lastname = u.username
    AND oa.site_id = CASE WHEN u.data_source = 12 THEN 3 ELSE u.data_source END
SET u.oa_delete = 1
WHERE (u.oa_delete = 0 OR u.oa_delete IS NULL)
  AND oa.oa_active_cnt = 0
  AND oa.oa_left_cnt > 0;

-- 确认受影响行数为 93 后再执行 COMMIT；否则 ROLLBACK
-- COMMIT;
-- ROLLBACK;


-- ---------------------------------------------------------------------
-- 第 2 步（预览）：OA 同分部全部在职，但 user.oa_delete = 1 的 989 人
--   分布：9 江苏康贝(445)、1 温州总部(268)、6 南雁分公司(243)、
--         2 柬埔寨爵味(18)、8 温州顺通(10)、5 越南德信(4)、7 越南巴啦啦(1)
-- ---------------------------------------------------------------------
SELECT
  u.id, u.username, u.mobile, u.data_source, s.site_name, u.oa_delete,
  oa.oa_cnt, oa.statuses, oa.max_modified
FROM user u
JOIN user_site s ON s.id = u.data_source
JOIN (
  SELECT
    o.lastname,
    CASE WHEN o.subcompanyid1 = '21' THEN 3 ELSE s1.id END AS site_id,
    COUNT(*) AS oa_cnt,
    SUM(CASE WHEN o.status IN ('4', '5', '6', '7') THEN 1 ELSE 0 END) AS oa_left_cnt,
    SUM(CASE WHEN o.status NOT IN ('4', '5', '6', '7') OR o.status IS NULL THEN 1 ELSE 0 END) AS oa_active_cnt,
    GROUP_CONCAT(DISTINCT o.status ORDER BY o.status) AS statuses,
    MAX(o.modified) AS max_modified
  FROM user_oa o
  JOIN user_site s1 ON s1.oa_subcompany_id = o.subcompanyid1
  GROUP BY o.lastname, site_id
) oa ON oa.lastname = u.username
    AND oa.site_id = CASE WHEN u.data_source = 12 THEN 3 ELSE u.data_source END
WHERE u.oa_delete = 1
  AND oa.oa_left_cnt = 0
  AND oa.oa_active_cnt > 0
ORDER BY u.data_source, u.username;

-- 第 2 步（执行）：恢复 989 人为在职（oa_delete = 0）
-- 建议先按单个基地试跑（例如先取消注释 AND u.data_source = 9）
START TRANSACTION;

UPDATE user u
JOIN (
  SELECT
    o.lastname,
    CASE WHEN o.subcompanyid1 = '21' THEN 3 ELSE s1.id END AS site_id,
    SUM(CASE WHEN o.status IN ('4', '5', '6', '7') THEN 1 ELSE 0 END) AS oa_left_cnt,
    SUM(CASE WHEN o.status NOT IN ('4', '5', '6', '7') OR o.status IS NULL THEN 1 ELSE 0 END) AS oa_active_cnt
  FROM user_oa o
  JOIN user_site s1 ON s1.oa_subcompany_id = o.subcompanyid1
  GROUP BY o.lastname, site_id
) oa ON oa.lastname = u.username
    AND oa.site_id = CASE WHEN u.data_source = 12 THEN 3 ELSE u.data_source END
SET u.oa_delete = 0
WHERE u.oa_delete = 1
  AND oa.oa_left_cnt = 0
  AND oa.oa_active_cnt > 0;
  -- AND u.data_source = 9;

-- 确认受影响行数为 989（或单基地 445）后再执行 COMMIT；否则 ROLLBACK
-- COMMIT;
-- ROLLBACK;


-- ---------------------------------------------------------------------
-- 回滚 SQL（如需要恢复到变更前状态）
-- ---------------------------------------------------------------------
-- UPDATE user u
-- JOIN user_bak_oa_fix_20261229 b ON b.id = u.id
-- SET u.oa_delete = b.oa_delete;
