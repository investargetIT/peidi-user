package com.cyanrocks.boilerplate.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.cyanrocks.boilerplate.constants.ErrorCodeEnum;
import com.cyanrocks.boilerplate.dao.entity.User;
import com.cyanrocks.boilerplate.dao.entity.UserSite;
import com.cyanrocks.boilerplate.dao.mapper.UserMapper;
import com.cyanrocks.boilerplate.dao.mapper.UserSiteMapper;
import com.cyanrocks.boilerplate.exception.BusinessException;
import com.cyanrocks.boilerplate.utils.PageUtils;
import com.cyanrocks.boilerplate.vo.request.UserUpdateRequest;
import com.cyanrocks.boilerplate.vo.response.PageResult;
import com.cyanrocks.boilerplate.vo.response.UserVO;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
public class UserService {

    private static final String USER_REDIS_KEY = "peidi:user:dingids";

    @Autowired
    private UserMapper userMapper;
    @Autowired
    private UserSiteMapper userSiteMapper;
    @Autowired
    private StringRedisTemplate stringRedisTemplate;

    public PageResult<UserVO> listUsers(String keyword, Long dataSource, Boolean oaDelete,
                                        Boolean hasDingId, int pageNum, int pageSize) {
        Map<Long, String> siteNameMap = loadSiteNameMap();
        return PageUtils.of(
                pageNum,
                pageSize,
                () -> userMapper.selectCount(buildQuery(keyword, dataSource, oaDelete, hasDingId)),
                (offset, size) -> {
                    LambdaQueryWrapper<User> wrapper = buildQuery(keyword, dataSource, oaDelete, hasDingId)
                            .select(User::getId, User::getUsername, User::getMobile, User::getEmail,
                                    User::getDataSource, User::getDingId, User::getDeptId,
                                    User::getJobNum, User::getOaDelete, User::getCreateTime)
                            .orderByDesc(User::getCreateTime, User::getId)
                            .last("LIMIT " + offset + ", " + size);
                    return userMapper.selectList(wrapper).stream()
                            .map(u -> toVO(u, siteNameMap))
                            .collect(Collectors.toList());
                }
        );
    }

    public UserVO getUserById(Long id) {
        User user = userMapper.selectOne(Wrappers.<User>lambdaQuery()
                .select(User::getId, User::getUsername, User::getMobile, User::getEmail,
                        User::getDataSource, User::getDingId, User::getDeptId,
                        User::getJobNum, User::getOaDelete, User::getCreateTime)
                .eq(User::getId, id));
        if (user == null) {
            throw new BusinessException(ErrorCodeEnum.USER_ACCOUNT_NOT_EXIST.getCode(), "USER_ACCOUNT_NOT_EXIST");
        }
        return toVO(user, loadSiteNameMap());
    }

    public UserVO updateUser(Long id, UserUpdateRequest req) {
        User existing = userMapper.selectById(id);
        if (existing == null) {
            throw new BusinessException(ErrorCodeEnum.USER_ACCOUNT_NOT_EXIST.getCode(), "USER_ACCOUNT_NOT_EXIST");
        }

        LambdaUpdateWrapper<User> updateWrapper = Wrappers.<User>lambdaUpdate().eq(User::getId, id);
        boolean hasUpdate = false;

        if (req.getMobile() != null) {
            String mobile = req.getMobile().trim();
            if (StringUtils.isNotEmpty(mobile) && !mobile.equals(existing.getMobile())) {
                Integer dup = userMapper.selectCount(Wrappers.<User>lambdaQuery()
                        .eq(User::getMobile, mobile).ne(User::getId, id));
                if (dup != null && dup > 0) {
                    throw new BusinessException(ErrorCodeEnum.PHONE_ACCOUNT_ALREADY_EXIST.getCode(),
                            "PHONE_ACCOUNT_ALREADY_EXIST");
                }
            }
            updateWrapper.set(User::getMobile, StringUtils.isEmpty(mobile) ? null : mobile);
            hasUpdate = true;
        }
        if (req.getEmail() != null) {
            String email = req.getEmail().trim();
            if (StringUtils.isNotEmpty(email) && !email.equals(existing.getEmail())) {
                Integer dup = userMapper.selectCount(Wrappers.<User>lambdaQuery()
                        .eq(User::getEmail, email).ne(User::getId, id));
                if (dup != null && dup > 0) {
                    throw new BusinessException(ErrorCodeEnum.EMAIL_ACCOUNT_ALREADY_EXIST.getCode(),
                            "EMAIL_ACCOUNT_ALREADY_EXIST");
                }
            }
            updateWrapper.set(User::getEmail, StringUtils.isEmpty(email) ? null : email);
            hasUpdate = true;
        }
        if (req.getDataSource() != null) {
            updateWrapper.set(User::getDataSource, req.getDataSource());
            hasUpdate = true;
        }
        if (req.getJobNum() != null) {
            updateWrapper.set(User::getJobNum, StringUtils.trimToNull(req.getJobNum()));
            hasUpdate = true;
        }
        if (req.getDingId() != null) {
            updateWrapper.set(User::getDingId, StringUtils.trimToNull(req.getDingId()));
            hasUpdate = true;
        }
        if (req.getDeptId() != null) {
            updateWrapper.set(User::getDeptId, StringUtils.trimToNull(req.getDeptId()));
            hasUpdate = true;
        }
        if (req.getOaDelete() != null) {
            updateWrapper.set(User::getOaDelete, req.getOaDelete());
            hasUpdate = true;
        }

        if (hasUpdate) {
            userMapper.update(null, updateWrapper);
            String effectiveDingId = req.getDingId() != null
                    ? StringUtils.trimToNull(req.getDingId()) : existing.getDingId();
            if (Boolean.TRUE.equals(req.getOaDelete()) && StringUtils.isNotBlank(effectiveDingId)) {
                stringRedisTemplate.opsForSet().remove(USER_REDIS_KEY, effectiveDingId);
            }
        }
        return getUserById(id);
    }

    /**
     * 逻辑删除用户（置 oa_delete = true 并从 Redis 集合移除）
     */
    public void deleteUser(Long id) {
        User existing = userMapper.selectById(id);
        if (existing == null) {
            throw new BusinessException(ErrorCodeEnum.USER_ACCOUNT_NOT_EXIST.getCode(), "USER_ACCOUNT_NOT_EXIST");
        }
        userMapper.update(null, Wrappers.<User>lambdaUpdate()
                .eq(User::getId, id)
                .set(User::getOaDelete, true));
        if (StringUtils.isNotBlank(existing.getDingId())) {
            stringRedisTemplate.opsForSet().remove(USER_REDIS_KEY, existing.getDingId());
        }
    }

    private LambdaQueryWrapper<User> buildQuery(String keyword, Long dataSource,
                                                Boolean oaDelete, Boolean hasDingId) {
        LambdaQueryWrapper<User> wrapper = Wrappers.<User>lambdaQuery();
        if (dataSource != null) {
            wrapper.eq(User::getDataSource, dataSource);
        }
        if (oaDelete != null) {
            wrapper.eq(User::getOaDelete, oaDelete);
        }
        if (Boolean.TRUE.equals(hasDingId)) {
            wrapper.isNotNull(User::getDingId).ne(User::getDingId, "");
        } else if (Boolean.FALSE.equals(hasDingId)) {
            wrapper.and(w -> w.isNull(User::getDingId).or().eq(User::getDingId, ""));
        }
        if (StringUtils.isNotBlank(keyword)) {
            String kw = keyword.trim();
            wrapper.and(w -> w.like(User::getUsername, kw)
                    .or().like(User::getMobile, kw)
                    .or().like(User::getEmail, kw)
                    .or().like(User::getJobNum, kw));
        }
        return wrapper;
    }

    private Map<Long, String> loadSiteNameMap() {
        List<UserSite> sites = userSiteMapper.selectList(null);
        Map<Long, String> map = new HashMap<>();
        for (UserSite s : sites) {
            map.put(s.getId(), s.getSiteName());
        }
        return map;
    }

    private UserVO toVO(User user, Map<Long, String> siteNameMap) {
        UserVO vo = new UserVO();
        vo.setId(user.getId());
        vo.setUsername(user.getUsername());
        vo.setMobile(user.getMobile());
        vo.setEmail(user.getEmail());
        vo.setDataSource(user.getDataSource());
        vo.setSiteName(user.getDataSource() != null ? siteNameMap.get(user.getDataSource()) : null);
        vo.setDingId(user.getDingId());
        vo.setDeptId(user.getDeptId());
        vo.setJobNum(user.getJobNum());
        vo.setOaDelete(user.getOaDelete());
        vo.setCreateTime(user.getCreateTime());
        return vo;
    }
}
