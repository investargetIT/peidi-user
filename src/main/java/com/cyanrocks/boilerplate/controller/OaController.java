package com.cyanrocks.boilerplate.controller;

import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.cyanrocks.boilerplate.service.OaUserService;
import com.cyanrocks.boilerplate.utils.DingUtils;
import com.cyanrocks.boilerplate.utils.OaUtils;
import com.cyanrocks.boilerplate.vo.request.OaUserSyncRequest;
import com.cyanrocks.boilerplate.vo.response.OaUserVO;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import io.swagger.models.auth.In;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import javax.validation.Valid;
import java.util.List;

/**
 * @Author wjq
 * @Date 2024/10/15 15:21
 */
@RestController
@RequestMapping("/oa")
@Api(tags = {"oa接口"})
public class OaController {

    @Autowired
    private OaUtils oaUtils;
    @Autowired
    private OaUserService oaUserService;

    @GetMapping("/users")
    @ApiOperation(value = "查询OA人员列表（用于选择用户并默认回显邮箱、手机号和基地）")
    public List<OaUserVO> listOaUsers(
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "subcompanyId", required = false) String subcompanyId,
            @RequestParam(value = "includeInactive", required = false, defaultValue = "false") Boolean includeInactive) {
        return oaUserService.listOaUsers(keyword, subcompanyId, includeInactive);
    }

    @PostMapping("/users/sync")
    @ApiOperation(value = "从user_oa表同步创建user用户（用户只能来源于user_oa，手机号/邮箱默认取user_oa）")
    public OaUserVO syncUserFromOa(@Valid @RequestBody OaUserSyncRequest request) {
        return oaUserService.syncUserFromOa(request);
    }

    @GetMapping("/test")
    @ApiOperation(value = "测试")
    public String test(@RequestParam(value="curpage") Integer curpage) {
//        oaUtils.restfulTest(page);
        JSONObject jsonObject = new JSONObject();
        JSONObject params = new JSONObject();
        params.set("pagesize",100);
        params.set("curpage",curpage);
        jsonObject.set("params",params);
        return oaUtils.restful("https://oa.peidibrand.com:4433","/api/hrm/resful/getHrmUserInfoWithPage", JSONUtil.toJsonStr(jsonObject));
    }


}
