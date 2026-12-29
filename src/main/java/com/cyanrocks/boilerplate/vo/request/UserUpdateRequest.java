package com.cyanrocks.boilerplate.vo.request;

import io.swagger.annotations.ApiModel;
import io.swagger.annotations.ApiModelProperty;
import lombok.Data;

@Data
@ApiModel(value = "更新用户基础信息请求参数（仅更新非null字段，不修改密码）")
public class UserUpdateRequest {

    @ApiModelProperty(value = "手机号")
    private String mobile;

    @ApiModelProperty(value = "邮箱")
    private String email;

    @ApiModelProperty(value = "基地ID（user_site.id）")
    private Long dataSource;

    @ApiModelProperty(value = "工号")
    private String jobNum;

    @ApiModelProperty(value = "钉钉userId")
    private String dingId;

    @ApiModelProperty(value = "钉钉部门ID")
    private String deptId;

    @ApiModelProperty(value = "是否离职/OA删除")
    private Boolean oaDelete;
}
