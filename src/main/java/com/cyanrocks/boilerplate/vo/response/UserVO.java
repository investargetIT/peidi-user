package com.cyanrocks.boilerplate.vo.response;

import io.swagger.annotations.ApiModel;
import io.swagger.annotations.ApiModelProperty;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@ApiModel(value = "用户基础信息（不含密码）")
public class UserVO {

    @ApiModelProperty(value = "用户ID")
    private Long id;

    @ApiModelProperty(value = "用户名")
    private String username;

    @ApiModelProperty(value = "手机号")
    private String mobile;

    @ApiModelProperty(value = "邮箱")
    private String email;

    @ApiModelProperty(value = "基地ID（user_site.id）")
    private Long dataSource;

    @ApiModelProperty(value = "基地名称")
    private String siteName;

    @ApiModelProperty(value = "钉钉userId")
    private String dingId;

    @ApiModelProperty(value = "钉钉部门ID")
    private String deptId;

    @ApiModelProperty(value = "工号")
    private String jobNum;

    @ApiModelProperty(value = "是否已离职/在OA删除")
    private Boolean oaDelete;

    @ApiModelProperty(value = "创建时间")
    private LocalDateTime createTime;
}
