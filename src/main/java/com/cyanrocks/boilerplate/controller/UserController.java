package com.cyanrocks.boilerplate.controller;

import com.cyanrocks.boilerplate.service.UserService;
import com.cyanrocks.boilerplate.vo.request.UserUpdateRequest;
import com.cyanrocks.boilerplate.vo.response.PageResult;
import com.cyanrocks.boilerplate.vo.response.UserVO;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 用户表基础管理接口（新增统一走 POST /oa/users/sync，确保用户仅来自 user_oa）
 */
@RestController
@RequestMapping("/user/manage")
@Api(tags = {"用户管理基础接口"})
public class UserController {

    @Autowired
    private UserService userService;

    @GetMapping
    @ApiOperation(value = "分页查询用户列表")
    public PageResult<UserVO> listUsers(
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "dataSource", required = false) Long dataSource,
            @RequestParam(value = "oaDelete", required = false) Boolean oaDelete,
            @RequestParam(value = "hasDingId", required = false) Boolean hasDingId,
            @RequestParam(value = "pageNum", required = false, defaultValue = "1") int pageNum,
            @RequestParam(value = "pageSize", required = false, defaultValue = "10") int pageSize) {
        return userService.listUsers(keyword, dataSource, oaDelete, hasDingId, pageNum, pageSize);
    }

    @GetMapping("/{id}")
    @ApiOperation(value = "查询单个用户详情")
    public UserVO getUserById(@PathVariable("id") Long id) {
        return userService.getUserById(id);
    }

    @PutMapping("/{id}")
    @ApiOperation(value = "更新用户基础信息（不修改密码）")
    public UserVO updateUser(@PathVariable("id") Long id, @RequestBody UserUpdateRequest request) {
        return userService.updateUser(id, request);
    }

    @DeleteMapping("/{id}")
    @ApiOperation(value = "逻辑删除用户（置 oa_delete = true）")
    public void deleteUser(@PathVariable("id") Long id) {
        userService.deleteUser(id);
    }
}
