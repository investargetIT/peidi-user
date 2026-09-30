package com.cyanrocks.boilerplate.vo.dto;

import lombok.Data;

import java.math.BigDecimal;

/**
 * 团建费最终数据格式（团建经费采集文档20260917.md）
 * 由「参加人员信息」TableField的value字符串解析而来（语义月份由LLM理解，部门id由Java从表单提取）
 * @Author yangshihao
 * @Date 2026/9/28
 */
@Data
public class AttendanceTeamBuildingExpenseDTO {

    /** 参加人姓名 */
    private String userName;

    /** 参加人钉钉userId（表单extendValue里的emplId） */
    private String emplId;

    /** 部门id（行级取「参加人员部门」extendValue[0].itemId，兜底表级「申请部门」itemId） */
    private String deptId;

    /** 团建费归属月份，格式yyyy-MM，如2026-01 */
    private String filingDate;

    /** 该月团建金额（元） */
    private BigDecimal amount;

}
