package com.cyanrocks.boilerplate.vo.request;

import io.swagger.annotations.ApiModel;
import io.swagger.annotations.ApiModelProperty;
import lombok.Data;

import javax.validation.constraints.NotBlank;

@Data
@ApiModel(value = "从user_oa同步创建用户请求参数")
public class OaUserSyncRequest {

    @NotBlank(message = "oaId不能为空")
    @ApiModelProperty(value = "泛微OA人员ID（必须存在于user_oa表）", required = true)
    private String oaId;

    @NotBlank(message = "password不能为空")
    @ApiModelProperty(value = "登录密码", required = true)
    private String password;

    @ApiModelProperty(value = "手机号（不传则默认使用user_oa.mobile）")
    private String mobile;

    @ApiModelProperty(value = "邮箱（不传则默认使用user_oa.email）")
    private String email;

    @ApiModelProperty(value = "钉钉userId（可选）")
    private String dingId;
}
