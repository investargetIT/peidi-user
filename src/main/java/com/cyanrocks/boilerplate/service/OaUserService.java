package com.cyanrocks.boilerplate.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.cyanrocks.boilerplate.constants.ErrorCodeEnum;
import com.cyanrocks.boilerplate.dao.entity.User;
import com.cyanrocks.boilerplate.dao.entity.UserOa;
import com.cyanrocks.boilerplate.dao.entity.UserSite;
import com.cyanrocks.boilerplate.dao.mapper.UserMapper;
import com.cyanrocks.boilerplate.dao.mapper.UserOaMapper;
import com.cyanrocks.boilerplate.dao.mapper.UserSiteMapper;
import com.cyanrocks.boilerplate.exception.BusinessException;
import com.cyanrocks.boilerplate.vo.request.OaUserSyncRequest;
import com.cyanrocks.boilerplate.vo.response.OaUserVO;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

@Service
public class OaUserService {

    private static final Logger LOG = LoggerFactory.getLogger(OaUserService.class);

    private static final Set<String> ACTIVE_OA_STATUSES =
            Collections.unmodifiableSet(new HashSet<>(Arrays.asList("0", "1", "2", "3")));

    private static final String SYNC_LOCK_KEY_PREFIX = "peidi:user:oa:sync:lock:";
    private static final long SYNC_LOCK_TIMEOUT_SECONDS = 30L;

    /** 上海哈宠(21) 在 user 表统一归类到佩蒂智创杭州(3) */
    private static final String SHANGHAI_HACHONG_SUBCOMPANY_ID = "21";
    private static final long HANGZHOU_SITE_ID = 3L;

    @Autowired
    private UserOaMapper userOaMapper;
    @Autowired
    private UserMapper userMapper;
    @Autowired
    private UserSiteMapper userSiteMapper;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private StringRedisTemplate stringRedisTemplate;

    /**
     * 查询 user_oa 人员列表，默认只返回在职人员并回显邮箱、手机号及映射后的基地ID
     */
    public List<OaUserVO> listOaUsers(String keyword, String subcompanyId, Boolean includeInactive) {
        LambdaQueryWrapper<UserOa> wrapper = Wrappers.<UserOa>lambdaQuery();
        if (!Boolean.TRUE.equals(includeInactive)) {
            wrapper.in(UserOa::getStatus, ACTIVE_OA_STATUSES);
        }
        if (StringUtils.isNotBlank(subcompanyId)) {
            wrapper.eq(UserOa::getSubcompanyid1, subcompanyId.trim());
        }
        if (StringUtils.isNotBlank(keyword)) {
            String kw = keyword.trim();
            wrapper.and(w -> w.like(UserOa::getLastname, kw).or().like(UserOa::getWorkcode, kw));
        }
        wrapper.orderByAsc(UserOa::getLastname).last("LIMIT 100");

        List<UserOa> oaUsers = userOaMapper.selectList(wrapper);
        if (oaUsers.isEmpty()) {
            return Collections.emptyList();
        }

        List<UserSite> allSites = userSiteMapper.selectList(null);
        Map<String, Long> subcompanyToSiteId = buildSubcompanySiteMap(allSites);
        Map<Long, String> siteNameMap = buildSiteNameMap(allSites);

        // 批量查询 user 表，标记是否已存在并回显已有 dingId / deptId / isSend
        Set<String> mobiles = oaUsers.stream().map(UserOa::getMobile).filter(StringUtils::isNotBlank).collect(Collectors.toSet());
        Set<String> emails = oaUsers.stream().map(UserOa::getEmail).filter(StringUtils::isNotBlank).collect(Collectors.toSet());
        Set<String> names = oaUsers.stream().map(UserOa::getLastname).filter(StringUtils::isNotBlank).collect(Collectors.toSet());

        Map<String, User> mobileToUser = new HashMap<>();
        Map<String, User> emailToUser = new HashMap<>();
        Map<String, User> nameSiteToUser = new HashMap<>();

        if (!mobiles.isEmpty() || !emails.isEmpty() || !names.isEmpty()) {
            LambdaQueryWrapper<User> userWrapper = Wrappers.<User>lambdaQuery()
                    .select(User::getId, User::getUsername, User::getMobile, User::getEmail,
                            User::getDataSource, User::getDingId, User::getDeptId, User::getIsSend);
            userWrapper.and(w -> {
                boolean added = false;
                if (!mobiles.isEmpty()) {
                    w.in(User::getMobile, mobiles);
                    added = true;
                }
                if (!emails.isEmpty()) {
                    if (added) w.or();
                    w.in(User::getEmail, emails);
                    added = true;
                }
                if (!names.isEmpty()) {
                    if (added) w.or();
                    w.in(User::getUsername, names);
                }
            });
            for (User u : userMapper.selectList(userWrapper)) {
                if (StringUtils.isNotBlank(u.getMobile())) {
                    mobileToUser.putIfAbsent(u.getMobile(), u);
                }
                if (StringUtils.isNotBlank(u.getEmail())) {
                    emailToUser.putIfAbsent(u.getEmail(), u);
                }
                if (StringUtils.isNotBlank(u.getUsername()) && u.getDataSource() != null) {
                    nameSiteToUser.putIfAbsent(u.getUsername() + "#" + u.getDataSource(), u);
                }
            }
        }

        List<OaUserVO> result = new ArrayList<>(oaUsers.size());
        for (UserOa oa : oaUsers) {
            Long dataSource = resolveDataSource(oa.getSubcompanyid1(), subcompanyToSiteId);
            User existingUser = null;
            if (StringUtils.isNotBlank(oa.getMobile())) {
                existingUser = mobileToUser.get(oa.getMobile());
            }
            if (existingUser == null && StringUtils.isNotBlank(oa.getEmail())) {
                existingUser = emailToUser.get(oa.getEmail());
            }
            if (existingUser == null && StringUtils.isNotBlank(oa.getLastname()) && dataSource != null) {
                existingUser = nameSiteToUser.get(oa.getLastname() + "#" + dataSource);
            }

            result.add(buildOaUserVO(oa, dataSource, siteNameMap, oa.getMobile(), oa.getEmail(), existingUser));
        }
        return result;
    }

    /**
     * 严格基于 user_oa 表创建 user 记录；手机号/邮箱未传时默认取 user_oa 中对应字段
     */
    public OaUserVO syncUserFromOa(OaUserSyncRequest req) {
        String oaId = req.getOaId().trim();
        String lockKey = SYNC_LOCK_KEY_PREFIX + oaId;
        Boolean locked = stringRedisTemplate.opsForValue()
                .setIfAbsent(lockKey, "1", SYNC_LOCK_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        if (!Boolean.TRUE.equals(locked)) {
            throw new BusinessException(ErrorCodeEnum.DUPLICATE_REQUEST.getCode(), "DUPLICATE_REQUEST");
        }
        try {
            UserOa oa = userOaMapper.selectOne(Wrappers.<UserOa>lambdaQuery().eq(UserOa::getOaId, oaId));
            if (oa == null) {
                throw new BusinessException(ErrorCodeEnum.OA_USER_NOT_FOUND.getCode(), "OA用户不存在: oaId=" + oaId);
            }
            if (!ACTIVE_OA_STATUSES.contains(oa.getStatus())) {
                throw new BusinessException(ErrorCodeEnum.OA_USER_INACTIVE.getCode(),
                        "OA用户非在职状态，禁止同步创建: oaId=" + oaId + ", status=" + oa.getStatus());
            }

            String finalMobile = StringUtils.isNotBlank(req.getMobile())
                    ? req.getMobile().trim()
                    : StringUtils.trimToNull(oa.getMobile());
            String finalEmail = StringUtils.isNotBlank(req.getEmail())
                    ? req.getEmail().trim()
                    : StringUtils.trimToNull(oa.getEmail());

            if (finalMobile == null && finalEmail == null) {
                throw new BusinessException(ErrorCodeEnum.OA_USER_CONTACT_EMPTY.getCode(),
                        "OA用户手机号和邮箱均为空，请至少填写一项");
            }

            if (finalMobile != null && userMapper.selectOne(
                    Wrappers.<User>lambdaQuery().eq(User::getMobile, finalMobile)) != null) {
                throw new BusinessException(ErrorCodeEnum.PHONE_ACCOUNT_ALREADY_EXIST.getCode(),
                        "PHONE_ACCOUNT_ALREADY_EXIST");
            }
            if (finalEmail != null && userMapper.selectOne(
                    Wrappers.<User>lambdaQuery().eq(User::getEmail, finalEmail)) != null) {
                throw new BusinessException(ErrorCodeEnum.EMAIL_ACCOUNT_ALREADY_EXIST.getCode(),
                        "EMAIL_ACCOUNT_ALREADY_EXIST");
            }

            List<UserSite> allSites = userSiteMapper.selectList(null);
            Map<String, Long> subcompanyToSiteId = buildSubcompanySiteMap(allSites);
            Map<Long, String> siteNameMap = buildSiteNameMap(allSites);
            Long dataSource = resolveDataSource(oa.getSubcompanyid1(), subcompanyToSiteId);
            if (dataSource == null) {
                dataSource = HANGZHOU_SITE_ID;
            }

            User user = new User();
            user.setUsername(oa.getLastname());
            user.setMobile(finalMobile);
            user.setEmail(finalEmail);
            user.setPassword(passwordEncoder.encode(req.getPassword()));
            user.setDataSource(dataSource);
            user.setJobNum(StringUtils.trimToNull(oa.getWorkcode()));
            user.setDingId(StringUtils.trimToNull(req.getDingId()));
            user.setOaDelete(false);
            user.setIsSend(0);
            user.setCreateTime(LocalDateTime.now());

            try {
                userMapper.insert(user);
            } catch (DuplicateKeyException e) {
                LOG.warn("从OA同步用户并发冲突: oaId={}, mobile={}, email={}", oaId, finalMobile, finalEmail);
                throw new BusinessException(ErrorCodeEnum.DUPLICATE_REQUEST.getCode(), "用户已存在或重复提交");
            }

            LOG.info("从user_oa同步创建用户成功: oaId={}, userId={}, username={}, dataSource={}",
                    oaId, user.getId(), user.getUsername(), dataSource);

            return buildOaUserVO(oa, dataSource, siteNameMap, finalMobile, finalEmail, user);
        } finally {
            stringRedisTemplate.delete(lockKey);
        }
    }

    private OaUserVO buildOaUserVO(UserOa oa, Long dataSource, Map<Long, String> siteNameMap,
                                   String mobile, String email, User existingUser) {
        OaUserVO vo = new OaUserVO();
        vo.setOaId(oa.getOaId());
        vo.setLastname(oa.getLastname());
        vo.setUsername(oa.getLastname());
        vo.setWorkcode(oa.getWorkcode());
        vo.setJobNum(StringUtils.trimToNull(oa.getWorkcode()));
        vo.setStatus(oa.getStatus());
        vo.setOaDelete(!ACTIVE_OA_STATUSES.contains(oa.getStatus()));
        vo.setSubcompanyId(oa.getSubcompanyid1());
        vo.setSubcompanyName(oa.getSubcompanyname());
        vo.setDepartmentId(oa.getDepartmentid());
        vo.setDepartmentName(oa.getDepartmentname());
        vo.setDataSource(dataSource);
        vo.setSiteName(dataSource != null ? siteNameMap.get(dataSource) : null);
        vo.setMobile(mobile);
        vo.setEmail(email);
        vo.setDingId(existingUser != null ? existingUser.getDingId() : null);
        vo.setDeptId(existingUser != null ? existingUser.getDeptId() : null);
        vo.setIsSend(existingUser != null && existingUser.getIsSend() != null ? existingUser.getIsSend() : 0);
        vo.setExistsInUser(existingUser != null);
        vo.setExistingUserId(existingUser != null ? existingUser.getId() : null);
        return vo;
    }

    private Map<String, Long> buildSubcompanySiteMap(List<UserSite> sites) {
        Map<String, Long> map = new HashMap<>();
        for (UserSite site : sites) {
            if (StringUtils.isNotBlank(site.getOaSubcompanyId())) {
                map.put(site.getOaSubcompanyId().trim(), site.getId());
            }
        }
        return map;
    }

    private Map<Long, String> buildSiteNameMap(List<UserSite> sites) {
        Map<Long, String> map = new HashMap<>();
        for (UserSite site : sites) {
            map.put(site.getId(), site.getSiteName());
        }
        return map;
    }

    private Long resolveDataSource(String subcompanyId, Map<String, Long> subcompanyToSiteId) {
        if (StringUtils.isBlank(subcompanyId)) {
            return null;
        }
        String trimmed = subcompanyId.trim();
        if (SHANGHAI_HACHONG_SUBCOMPANY_ID.equals(trimmed)) {
            return HANGZHOU_SITE_ID;
        }
        return subcompanyToSiteId.get(trimmed);
    }
}
