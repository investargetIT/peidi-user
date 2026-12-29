package com.cyanrocks.boilerplate.scheduled;

import cn.hutool.core.collection.CollectionUtil;
import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.baomidou.mybatisplus.core.toolkit.StringUtils;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.cyanrocks.boilerplate.dao.entity.AttendanceUser;
import com.cyanrocks.boilerplate.dao.entity.User;
import com.cyanrocks.boilerplate.dao.entity.UserOa;
import com.cyanrocks.boilerplate.dao.entity.UserSite;
import com.cyanrocks.boilerplate.dao.mapper.AttendanceUserMapper;
import com.cyanrocks.boilerplate.dao.mapper.UserInfoMapper;
import com.cyanrocks.boilerplate.dao.mapper.UserMapper;
import com.cyanrocks.boilerplate.dao.mapper.UserOaMapper;
import com.cyanrocks.boilerplate.dao.mapper.UserSiteMapper;
import com.cyanrocks.boilerplate.utils.DingTalkRobotUtils;
import com.cyanrocks.boilerplate.utils.DingUtils;
import com.cyanrocks.boilerplate.utils.OaUtils;
import com.cyanrocks.boilerplate.vo.dto.DingDepartmentDTO;
import com.cyanrocks.boilerplate.vo.dto.DingUserDTO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.net.URLEncoder;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * @Author wjq
 * @Date 2025/5/30 10:42
 */

@Component
public class ScheduledTasks {

    private static final Logger LOG = LoggerFactory.getLogger(ScheduledTasks.class);

    private static final String USER_REDIS_KEY = "peidi:user:dingids";
    private static final Set<String> LEFT_OA_STATUSES =
            Collections.unmodifiableSet(new HashSet<>(Arrays.asList("4", "5", "6", "7")));
    /** 上海哈宠(21 / 站点12) 统一归类到佩蒂智创杭州(3) */
    private static final String SHANGHAI_HACHONG_SUBCOMPANY_ID = "21";
    private static final long SHANGHAI_HACHONG_SITE_ID = 12L;
    private static final long HANGZHOU_SITE_ID = 3L;
    @Value("${union.send.kpi.id}")
    private String UNION_SEND_KPI_ID;
    @Value("${dingding.corpid}")
    private String DING_CORPID;
    @Value("${dingding.appkey}")
    private String DING_APPKEY;
    @Value("${pm.app.url}")
    private String PM_APP_URL;
    @Value("${oa.address}")
    private String oaUtilUrl;
    /** 标准工时考勤组ID（工时看板） */
    @Value("${attendance.group.id:209090469}")
    private Long ATTENDANCE_GROUP_ID;
    /** 人员同步通知钉钉群机器人 access_token */
    @Value("${user.sync.dingtalk.robot-token:}")
    private String USER_SYNC_ROBOT_TOKEN;


    @Autowired
    private UserMapper userMapper;
    @Autowired
    private UserInfoMapper userInfoMapper;
    @Autowired
    private AttendanceUserMapper attendanceUserMapper;
    @Autowired
    private com.cyanrocks.boilerplate.service.AttendanceRecordService attendanceRecordService;
    @Autowired
    private com.cyanrocks.boilerplate.service.AttendanceOvertimeService attendanceOvertimeService;
    @Autowired
    private com.cyanrocks.boilerplate.service.AttendanceDeptService attendanceDeptService;
    @Autowired
    private com.cyanrocks.boilerplate.service.AttendanceLeaveService attendanceLeaveService;
    @Autowired
    private com.cyanrocks.boilerplate.service.AttendanceTeamBuildingExpenseService attendanceTeamBuildingExpenseService;
    @Autowired
    private DingUtils dingUtils;
    @Autowired
    private DingTalkRobotUtils dingTalkRobotUtils;
    @Autowired
    private StringRedisTemplate stringRedisTemplate;
    @Autowired
    private OaUtils oaUtils;
    @Autowired
    private UserOaMapper userOaMapper;
    @Autowired
    private UserSiteMapper userSiteMapper;

    /**
     * 同步考勤组参与人员userId（每天早上9点30）
     * 数据来源：钉钉标准工时考勤组，全量同步到 attendance_user 表
     * 策略：新增的插入，考勤组中已移除的删除
     */
    @Scheduled(cron = "0 30 9 * * ?", zone = "Asia/Shanghai")
    public void syncAttendanceUsers() {
        LOG.info("考勤组人员同步开始: {}", new java.util.Date());
        List<String> remoteUserIds = dingUtils.getAllAttendanceGroupUsers(ATTENDANCE_GROUP_ID);
        if (CollectionUtil.isEmpty(remoteUserIds)) {
            LOG.error("考勤组人员同步失败: 获取考勤组人员列表为空, groupId={}", ATTENDANCE_GROUP_ID);
            return;
        }
        // 转成Set便于比对
        java.util.Set<String> remoteSet = new java.util.HashSet<>(remoteUserIds);
        // 查询库中已有数据
        List<AttendanceUser> dbUsers = attendanceUserMapper.selectList(null);
        java.util.Set<String> dbSet = new java.util.HashSet<>();
        for (AttendanceUser dbUser : dbUsers) {
            dbSet.add(dbUser.getDingUserId());
        }
        LocalDateTime now = LocalDateTime.now();
        // 1. 新增：钉钉有、库里没有的
        int insertCount = 0;
        for (String dingUserId : remoteSet) {
            if (!dbSet.contains(dingUserId)) {
                AttendanceUser attendanceUser = new AttendanceUser();
                attendanceUser.setDingUserId(dingUserId);
                attendanceUser.setGroupId(ATTENDANCE_GROUP_ID);
                attendanceUser.setCreateTime(now);
                attendanceUser.setUpdateTime(now);
                attendanceUserMapper.insert(attendanceUser);
                insertCount++;
            }
        }
        // 2. 删除：库里有、钉钉没有的（已移出考勤组）
        int deleteCount = 0;
        for (AttendanceUser dbUser : dbUsers) {
            if (!remoteSet.contains(dbUser.getDingUserId())) {
                attendanceUserMapper.deleteById(dbUser.getId());
                deleteCount++;
            }
        }
        LOG.info("考勤组人员同步结束: 远程人数={}, 新增={}, 移除={}, 库中保留={}",
                remoteSet.size(), insertCount, deleteCount, remoteSet.size());
        // 3. 补充未登录系统用户的姓名（无法通过 dingUserId 关联到 user 表的用户）
        fillOtherNameForUnmatchedUsers();
    }

    /**
     * 通过 AttendanceUser.dingUserId 关联 User.ding_id，
     * 对关联不到的用户（从未登录过系统），调用钉钉「查询用户详情」接口获取姓名，
     * 保存到 AttendanceUser.otherName
     */
    private void fillOtherNameForUnmatchedUsers() {
        // 查询尚未获取到姓名的考勤人员
        List<AttendanceUser> pendingUsers = attendanceUserMapper.selectList(
                Wrappers.<AttendanceUser>lambdaQuery().isNull(AttendanceUser::getOtherName));
        if (CollectionUtil.isEmpty(pendingUsers)) {
            LOG.info("考勤人员姓名补充: 无待处理数据");
            return;
        }
        // 查询这些钉钉ID中已登录过系统（user表存在）的用户
        List<String> dingUserIds = new ArrayList<>();
        for (AttendanceUser attendanceUser : pendingUsers) {
            dingUserIds.add(attendanceUser.getDingUserId());
        }
        List<User> matchedUsers = userMapper.selectList(
                Wrappers.<User>lambdaQuery()
                        .in(User::getDingId, dingUserIds)
                        .isNotNull(User::getDingId));
        java.util.Set<String> matchedDingIds = new java.util.HashSet<>();
        for (User user : matchedUsers) {
            matchedDingIds.add(user.getDingId());
        }
        LocalDateTime now = LocalDateTime.now();
        int fillCount = 0;
        for (AttendanceUser attendanceUser : pendingUsers) {
            // 已登录过系统的用户，姓名可从 user 表关联获取，无需处理
            if (matchedDingIds.contains(attendanceUser.getDingUserId())) {
                continue;
            }
            try {
                // 调用钉钉「查询用户详情」接口获取姓名
                JSONObject userInfo = dingUtils.getUserinfoByUserid(attendanceUser.getDingUserId());
                String name = null == userInfo ? null : userInfo.getStr("name");
                if (StringUtils.isNotBlank(name)) {
                    attendanceUser.setOtherName(name);
                    attendanceUser.setUpdateTime(now);
                    attendanceUserMapper.updateById(attendanceUser);
                    fillCount++;
                } else {
                    LOG.warn("获取考勤人员姓名失败(用户不存在或姓名为空): dingUserId={}", attendanceUser.getDingUserId());
                }
            } catch (Exception e) {
                LOG.error("获取考勤人员姓名异常: dingUserId={}, 原因: {}", attendanceUser.getDingUserId(), e.getMessage());
            }
        }
        LOG.info("考勤人员姓名补充结束: 待处理={}, 已登录系统={}, 从钉钉获取姓名={}",
                pendingUsers.size(), matchedDingIds.size(), fillCount);
    }

    /**
     * 同步昨天的打卡结果（每天早上9点40）
     * 前置条件：8点的考勤组人员同步已完成（attendance_user 表有数据）
     * 幂等：按recordId upsert，重复执行安全，漏数据时可手动重跑
     */
    @Scheduled(cron = "0 40 9 * * ?", zone = "Asia/Shanghai")
    public void syncYesterdayAttendanceRecords() {
        LOG.info("昨日打卡结果同步开始: {}", new java.util.Date());
        try {
            LocalDate yesterday = LocalDate.now().minusDays(1);
            int count = attendanceRecordService.syncAttendanceRecords(yesterday);
            LOG.info("昨日打卡结果同步结束: 日期={}, 处理记录数={}", yesterday, count);
        } catch (Exception e) {
            LOG.error("昨日打卡结果同步失败: {}", e.getMessage(), e);
        }
    }

    /**
     * 补全用户部门ID（每天早上9点35）
     * 目标用户条件：在职(oa_delete=0) 且 data_source=3 且 dept_id为空 且 ding_id不为空，
     * 调钉钉「查询用户详情」取 dept_id_list[0] 回填 user.dept_id（钉钉员工部门ID获取20260929.md）
     * 幂等：dept_id为空才处理，回填成功后不再查询
     */
    @Scheduled(cron = "0 35 9 * * ?", zone = "Asia/Shanghai")
    public void syncUserDeptIds() {
        LOG.info("用户部门ID补全开始: {}", new java.util.Date());
        try {
            List<User> pendingUsers = userMapper.selectList(
                    Wrappers.<User>lambdaQuery()
                            .eq(User::getOaDelete, false)
                            .eq(User::getDataSource, 3L)
                            .isNull(User::getDeptId)
                            .isNotNull(User::getDingId));
            if (CollectionUtil.isEmpty(pendingUsers)) {
                LOG.info("用户部门ID补全: 无待处理数据");
                return;
            }
            int success = 0, notFound = 0, fail = 0;
            for (User user : pendingUsers) {
                try {
                    // 调钉钉「查询用户详情」接口，取dept_id_list[0]作为部门ID
                    JSONObject userInfo = dingUtils.getUserinfoByUserid(user.getDingId());
                    if (null == userInfo) {
                        // 用户不存在（已离职或被删除），不回填，等离职检查任务处理
                        notFound++;
                        LOG.warn("用户部门ID补全跳过(钉钉用户不存在): userId={}, dingId={}", user.getId(), user.getDingId());
                        continue;
                    }
                    JSONArray deptIdList = userInfo.getJSONArray("dept_id_list");
                    if (null != deptIdList && !deptIdList.isEmpty()) {
                        Object first = deptIdList.get(0);
                        String deptId = null == first ? null : String.valueOf(first instanceof JSONObject
                                ? ((JSONObject) first).get("dept_id") : first);
                        if (StringUtils.isNotBlank(deptId)) {
                            // 只更新dept_id列（不用updateById全字段更新，避免密码等字段参与SQL日志替换/覆盖风险）
                            userMapper.update(null, Wrappers.<User>lambdaUpdate()
                                    .eq(User::getId, user.getId())
                                    .set(User::getDeptId, deptId));
                            success++;
                        } else {
                            fail++;
                            LOG.warn("用户部门ID补全失败(dept_id_list[0]为空): userId={}, dingId={}", user.getId(), user.getDingId());
                        }
                    } else {
                        fail++;
                        LOG.warn("用户部门ID补全失败(dept_id_list为空): userId={}, dingId={}", user.getId(), user.getDingId());
                    }
                } catch (Exception e) {
                    fail++;
                    LOG.error("用户部门ID补全异常: userId={}, dingId={}, 原因: {}", user.getId(), user.getDingId(), e.getMessage());
                }
            }
            LOG.info("用户部门ID补全结束: 待处理={}, 成功={}, 钉钉用户不存在={}, 失败={}",
                    pendingUsers.size(), success, notFound, fail);
        } catch (Exception e) {
            LOG.error("用户部门ID补全任务异常: {}", e.getMessage(), e);
        }
    }

    /**
     * 同步近7天的加班审批（每天早上9点50）
     * 按审批发起时间拉取已完成的加班申请，滚动7天窗口
     * （加班审批可能在加班日期之后几天才审批完成，只同步昨天会漏数据）
     * 幂等：按审批实例ID upsert，重复执行安全
     */
    @Scheduled(cron = "0 50 9 * * ?", zone = "Asia/Shanghai")
    public void syncOvertimeApprovals() {
        LOG.info("加班审批同步开始: {}", new java.util.Date());
        try {
            LocalDate endDate = LocalDate.now().minusDays(1);
            LocalDate startDate = endDate.minusDays(6);
            int count = attendanceOvertimeService.syncOvertimeApprovals(startDate, endDate);
            LOG.info("加班审批同步结束: {} ~ {}, 处理记录数={}", startDate, endDate, count);
        } catch (Exception e) {
            LOG.error("加班审批同步失败: {}", e.getMessage(), e);
        }
    }

    /**
     * 同步近7天的团建费审批（每天早上10点05）
     * 按审批发起时间拉取已完成的团建费申请，滚动7天窗口
     * 幂等：按 审批实例ID+钉钉userId+归属月份 upsert，重复执行安全
     * 「参加人员信息」value字符串解析（含语义月份理解）由 AttendanceTeamBuildingExpenseService.parseTableValue 实现
     */
    @Scheduled(cron = "0 5 10 * * ?", zone = "Asia/Shanghai")
    public void syncTeamBuildingExpenses() {
        LOG.info("团建费审批同步开始: {}", new java.util.Date());
        try {
            LocalDate endDate = LocalDate.now().minusDays(1);
            LocalDate startDate = endDate.minusDays(6);
            int count = attendanceTeamBuildingExpenseService.syncAttendanceTeamBuildingExpenses(startDate, endDate);
            LOG.info("团建费审批同步结束: {} ~ {}, 处理记录数={}", startDate, endDate, count);
        } catch (Exception e) {
            LOG.error("团建费审批同步失败: {}", e.getMessage(), e);
        }
    }

    /**
     * 同步近7天的请假信息（每天早上9点55）
     * 拉取钉钉请假状态（getleavestatus），滚动7天窗口，
     * 用于每日工时汇总的请假标记（leave: true/false）
     * 幂等：按 钉钉userId+开始/结束时间+假种code upsert，重复执行安全
     */
    @Scheduled(cron = "0 55 9 * * ?", zone = "Asia/Shanghai")
    public void syncLeaveRecords() {
        LOG.info("请假信息同步开始: {}", new java.util.Date());
        try {
            LocalDate endDate = LocalDate.now();
            LocalDate startDate = endDate.minusDays(6);
            int count = attendanceLeaveService.syncLeaveRecords(startDate, endDate);
            LOG.info("请假信息同步结束: {} ~ {}, 处理记录数={}", startDate, endDate, count);
        } catch (Exception e) {
            LOG.error("请假信息同步失败: {}", e.getMessage(), e);
        }
    }

    /**
     * 同步钉钉部门树 + 考勤人员所属部门（每天早上10点13分，错开整点高峰避免钉钉QPS限流）
     * 从根部门递归拉取部门架构，落库 attendance_dept 表，
     * 并回填 attendance_user 表的 dept_id/dept_name
     * 部门架构变动频率低，每天一次足够；幂等可重跑
     */
    @Scheduled(cron = "0 13 10 * * ?", zone = "Asia/Shanghai")
    public void syncDepartments() {
        LOG.info("部门架构同步开始: {}", new java.util.Date());
        try {
            int count = attendanceDeptService.syncDepartments();
            LOG.info("部门架构同步结束: 部门数={}", count);
        } catch (Exception e) {
            LOG.error("部门架构同步失败: {}", e.getMessage(), e);
        }
    }

    /**
     * Cron表达式任务（每天9点）
     * 格式：秒 分 时 日 月 周
     */
    @Scheduled(cron = "0 0 9 * * ?", zone = "Asia/Shanghai")
    public void deleteUserInfo() {
        LOG.info("离职用户处理开始: {}", new java.util.Date());
        List<User> userList = userMapper.selectList(Wrappers.<User>lambdaQuery().isNotNull(User::getDingId));
        int dingMarkedLeftCount = 0;
        int dingCheckErrorCount = 0;
        //数据同步来自dingding
        for (User user : userList) {
            try {
                JSONObject jsonObject = dingUtils.getUserinfoByUserid(user.getDingId());
                if (null == jsonObject) {
                    // 用户不存在（已离职），设置oaDelete=true
                    user.setOaDelete(true);
                    userMapper.updateById(user);
                    // 从Redis中移除离职用户
                    stringRedisTemplate.opsForSet().remove(USER_REDIS_KEY, user.getDingId());
                    dingMarkedLeftCount++;
                    LOG.info("用户已离职: userId={}, dingId={}", user.getId(), user.getDingId());
                }
                if (Boolean.TRUE.equals(user.getOaDelete()) && jsonObject != null) {
                    //debug : 实际用户没有在dd中删除,因为网络等其他原因被删除的时候在此debug
                }
            } catch (Exception e) {
                dingCheckErrorCount++;
                // API调用失败（网络异常、Token过期等），不设置oaDelete，记录日志
                LOG.error("检查用户离职状态失败, userId={}, dingId={}: {}", user.getId(), user.getDingId(), e.getMessage());
            }
        }
        // 数据同步来自温州总部 OA：先全量 upsert 同步 user_oa 表，再按分部对齐判定离职
        Map<String, Integer> oaSyncStats;
        try {
            oaSyncStats = oaUtils.syncAllOaUsers(oaUtilUrl);
        } catch (Exception e) {
            LOG.error("OA全量同步user_oa失败，跳过本次OA离职判定: {}", e.getMessage(), e);
            sendUserSyncNotify("失败", dingMarkedLeftCount, dingCheckErrorCount, null, 0, 0, 0, e.getMessage());
            LOG.info("离职用户处理结束: {}", new java.util.Date());
            return;
        }

        // 构建 泛微分部ID -> user_site.id 映射（21 上海哈宠归入 3 佩蒂智创杭州）
        List<UserSite> sites = userSiteMapper.selectList(
                Wrappers.<UserSite>lambdaQuery().isNotNull(UserSite::getOaSubcompanyId));
        Map<String, Long> subcompanyToSiteId = new HashMap<>();
        for (UserSite site : sites) {
            if (StringUtils.isNotBlank(site.getOaSubcompanyId())) {
                subcompanyToSiteId.put(site.getOaSubcompanyId().trim(), site.getId());
            }
        }

        // 将最新 user_oa 记录按「姓名#基地ID」分组，仅当同分部同名全部记录均为离职(4/5/6/7)时才标记离职
        List<UserOa> allOaUsers = userOaMapper.selectList(
                Wrappers.<UserOa>lambdaQuery()
                        .select(UserOa::getOaId, UserOa::getLastname, UserOa::getSubcompanyid1,
                                UserOa::getStatus, UserOa::getMobile));
        Map<String, List<UserOa>> oaGroupMap = new HashMap<>();
        for (UserOa oa : allOaUsers) {
            if (StringUtils.isBlank(oa.getLastname()) || StringUtils.isBlank(oa.getSubcompanyid1())) {
                continue;
            }
            String subId = oa.getSubcompanyid1().trim();
            Long mappedSiteId = SHANGHAI_HACHONG_SUBCOMPANY_ID.equals(subId)
                    ? HANGZHOU_SITE_ID : subcompanyToSiteId.get(subId);
            if (mappedSiteId == null) {
                continue;
            }
            String key = oa.getLastname().trim() + "#" + mappedSiteId;
            oaGroupMap.computeIfAbsent(key, k -> new ArrayList<>()).add(oa);
        }

        // 仅检查尚未标记离职的用户（含带 ding_id 的用户，与钉钉检查并行生效）
        List<User> activeUsers = userMapper.selectList(
                Wrappers.<User>lambdaQuery()
                        .select(User::getId, User::getUsername, User::getMobile,
                                User::getDataSource, User::getDingId, User::getOaDelete)
                        .and(w -> w.eq(User::getOaDelete, false).or().isNull(User::getOaDelete)));
        int markedLeftCount = 0;
        int skippedMixedCount = 0;
        for (User user : activeUsers) {
            if (StringUtils.isBlank(user.getUsername()) || user.getDataSource() == null) {
                continue;
            }
            long userSiteId = Long.valueOf(SHANGHAI_HACHONG_SITE_ID).equals(user.getDataSource())
                    ? HANGZHOU_SITE_ID : user.getDataSource();
            String key = user.getUsername().trim() + "#" + userSiteId;
            List<UserOa> matchedOas = oaGroupMap.get(key);
            if (CollectionUtil.isEmpty(matchedOas)) {
                continue;
            }
            List<UserOa> notLeftList = matchedOas.stream()
                    .filter(oa -> !LEFT_OA_STATUSES.contains(oa.getStatus()))
                    .collect(Collectors.toList());
            if (CollectionUtil.isNotEmpty(notLeftList)) {
                if (matchedOas.size() >= 2 && notLeftList.size() < matchedOas.size()) {
                    skippedMixedCount++;
                    LOG.warn("OA离职用户处理跳过: userId={}, username={}, siteId={} 在同分部存在{}条OA记录, 其中{}条状态非离职({}), 疑似同名不同人或转岗",
                            user.getId(), user.getUsername(), userSiteId, matchedOas.size(), notLeftList.size(),
                            notLeftList.stream().map(UserOa::getStatus).collect(Collectors.joining(",")));
                }
                continue;
            }
            // 同分部同名所有 OA 记录均为离职状态(4/5/6/7)，仅更新 oa_delete 列
            userMapper.update(null, Wrappers.<User>lambdaUpdate()
                    .eq(User::getId, user.getId())
                    .set(User::getOaDelete, true));
            if (StringUtils.isNotBlank(user.getDingId())) {
                stringRedisTemplate.opsForSet().remove(USER_REDIS_KEY, user.getDingId());
            }
            markedLeftCount++;
            LOG.info("OA离职用户处理成功: userId={}, username={}, siteId={}, dingId={}, 匹配OA条数={}",
                    user.getId(), user.getUsername(), userSiteId, user.getDingId(), matchedOas.size());
        }
        LOG.info("OA离职用户判定完成: 在职待检={}, 标记离职={}, 混合状态跳过={}",
                activeUsers.size(), markedLeftCount, skippedMixedCount);
        sendUserSyncNotify("成功", dingMarkedLeftCount, dingCheckErrorCount, oaSyncStats,
                activeUsers.size(), markedLeftCount, skippedMixedCount, null);

        LOG.info("离职用户处理结束: {}", new java.util.Date());
    }

    /**
     * 推送人员同步结果到钉钉群机器人（标题：人员同步通知）
     */
    private void sendUserSyncNotify(String result, int dingMarkedLeftCount, int dingCheckErrorCount,
                                    Map<String, Integer> oaSyncStats, int oaActiveChecked,
                                    int oaMarkedLeftCount, int oaSkippedMixedCount, String errorMsg) {
        StringBuilder sb = new StringBuilder();
        sb.append("人员同步通知\n");
        sb.append("状态：").append(result).append("\n");
        sb.append("时间：").append(LocalDateTime.now().withNano(0).toString().replace('T', ' ')).append("\n");
        sb.append("钉钉检查：标记离职 ").append(dingMarkedLeftCount).append(" 人，接口异常 ").append(dingCheckErrorCount).append(" 人\n");
        if (oaSyncStats != null) {
            sb.append("OA同步user_oa：拉取 ").append(oaSyncStats.getOrDefault("fetched", 0))
                    .append("，新增 ").append(oaSyncStats.getOrDefault("inserted", 0))
                    .append("，更新 ").append(oaSyncStats.getOrDefault("updated", 0))
                    .append("，未变 ").append(oaSyncStats.getOrDefault("unchanged", 0))
                    .append("，跳过 ").append(oaSyncStats.getOrDefault("skipped", 0)).append("\n");
            sb.append("OA离职判定：在职待检 ").append(oaActiveChecked)
                    .append(" 人，标记离职 ").append(oaMarkedLeftCount)
                    .append(" 人，混合状态跳过 ").append(oaSkippedMixedCount).append(" 人");
        } else {
            sb.append("OA同步user_oa失败：").append(errorMsg);
        }
        dingTalkRobotUtils.sendText(USER_SYNC_ROBOT_TOKEN, sb.toString());
    }

    /**
     * 检测当天创建但在Redis中不存在的用户（每10分钟执行一次）
     * 输出不存在的用户钉钉ID
     */
//    @Scheduled(cron = "0 */10 * * * ?")
//    @Scheduled(fixedRate = 10000)
    public void checkNewUsersNotInRedis() {
        LOG.info("检测新用户开始: {}", new java.util.Date());

        // 查询没有发送的用户
        List<User> todayUsers = userMapper.selectList(
                Wrappers.<User>lambdaQuery()
                        .eq(User::getIsSend, 0)
        );
        for (User user : todayUsers) {
            //待通知人的ddId
            JSONObject userInfo = dingUtils.getUserinfoByUserid(user.getDingId());
            String unionId = userInfo.getStr("unionid");
            List<String> list = Arrays.asList(
                    unionId
            );
            JSONObject userinfoByUserid = dingUtils.getUserinfoByUserid(user.getDingId());
            DingUserDTO dataUser = userinfoByUserid.toBean(DingUserDTO.class);
            Long deptId = dataUser.getDept_order_list().get(0).getDept_id();
            DingDepartmentDTO dataDepart = dingUtils.getDingDepartment(deptId).toBean(DingDepartmentDTO.class);
//            System.out.println();

            String appUrl = PM_APP_URL;
            String encodedUrl;
            try {
                encodedUrl = URLEncoder.encode(PM_APP_URL, "UTF-8");
            } catch (java.io.UnsupportedEncodingException e) {
                encodedUrl = PM_APP_URL;
            }
            String pcUrl = "dingtalk://dingtalkclient/action/openapp?corpid=" + DING_CORPID
                    + "&container_type=work_platform&app_id=0_" + DING_APPKEY
                    + "&redirect_type=jump&redirect_url=" + encodedUrl;
            String taskId = dingUtils.createTodoTask(UNION_SEND_KPI_ID, "新人入职:" + dataUser.getName() + " 部门:" + dataDepart.getName() + ",此用户是否需要配置绩效目标", list, null, appUrl, pcUrl, 10, System.currentTimeMillis() + 5 * 60 * 1000);
            if (StringUtils.isNotBlank(taskId)) {
                user.setIsSend(1);
                userMapper.updateById(user);
                LOG.info("通知绩效配置成功: {},任务id: {}", new java.util.Date(), taskId);
            } else {
                LOG.info("通知绩效配置失败: {}, 失败原因: {}", new java.util.Date(), "taskId为空");
            }

        }
        LOG.info("检测新用户结束: {}, 检测用户数: {}", new java.util.Date(), todayUsers.size());
    }


}

