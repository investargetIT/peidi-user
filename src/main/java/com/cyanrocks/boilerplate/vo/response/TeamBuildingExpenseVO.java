package com.cyanrocks.boilerplate.vo.response;

import lombok.Data;

import java.util.List;

/**
 * 团建费按人汇总VO（按人聚合，月份为该人所有归属月份列表）
 * @Author yangshihao
 * @Date 2026/9/29
 */
@Data
public class TeamBuildingExpenseVO {

    /** 参加人姓名 */
    private String userName;

    /** 系统用户ID（通过ding_user_id关联user表的ding_id获取，未注册用户为null） */
    private Long userId;

    /** 部门id（该人团建费归属部门，钉钉部门id；行级与表级都缺时为null） */
    private String deptId;

    /** 团建费归属月份列表（yyyy-MM，升序） */
    private List<String> filingDates;

}
