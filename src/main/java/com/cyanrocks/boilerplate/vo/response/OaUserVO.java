package com.cyanrocks.boilerplate.vo.response;

import io.swagger.annotations.ApiModel;
import io.swagger.annotations.ApiModelProperty;
import lombok.Data;

@Data
@ApiModel(value = "OA人员信息（用于从user_oa选择并回显创建用户）")
public class OaUserVO {

    @ApiModelProperty(value = "泛微OA人员ID（user_oa.oa_id）")
    private String oaId;

    @ApiModelProperty(value = "姓名（OA lastname）")
    private String lastname;

    @ApiModelProperty(value = "映射后的用户名（对应 user.username，同 lastname）")
    private String username;

    @ApiModelProperty(value = "工号（OA workcode）")
    private String workcode;

    @ApiModelProperty(value = "映射后的工号（对应 user.job_num，同 workcode）")
    private String jobNum;

    @ApiModelProperty(value = "OA状态（0试用 1正式 2临时 3试用延期 4解聘 5离职 6退休 7无效）")
    private String status;

    @ApiModelProperty(value = "映射后的离职标记（对应 user.oa_delete，OA状态4/5/6/7为true，否则false）")
    private Boolean oaDelete;

    @ApiModelProperty(value = "泛微分部ID（user_oa.subcompanyid1）")
    private String subcompanyId;

    @ApiModelProperty(value = "泛微分部名称")
    private String subcompanyName;

    @ApiModelProperty(value = "OA部门ID（user_oa.departmentid）")
    private String departmentId;

    @ApiModelProperty(value = "部门名称")
    private String departmentName;

    @ApiModelProperty(value = "映射后的基地ID（对应 user.data_source / user_site.id，其中分部21归入3）")
    private Long dataSource;

    @ApiModelProperty(value = "映射后的基地名称（user_site.site_name）")
    private String siteName;

    @ApiModelProperty(value = "手机号（对应 user.mobile，默认回显）")
    private String mobile;

    @ApiModelProperty(value = "邮箱（对应 user.email，默认回显）")
    private String email;

    @ApiModelProperty(value = "钉钉userId（对应 user.ding_id，user_oa无此字段；已存在用户时回显库中值）")
    private String dingId;

    @ApiModelProperty(value = "钉钉部门ID（对应 user.dept_id，user_oa无此字段；已存在用户时回显库中值）")
    private String deptId;

    @ApiModelProperty(value = "是否已发送绩效通知标记（对应 user.is_send，默认0）")
    private Integer isSend;

    @ApiModelProperty(value = "是否已在user表中存在")
    private Boolean existsInUser;

    @ApiModelProperty(value = "已存在的user.id")
    private Long existingUserId;
}
