package com.cyanrocks.boilerplate.dao.entity;

import lombok.Data;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.GeneratedValue;
import javax.persistence.GenerationType;
import javax.persistence.Id;
import javax.persistence.Table;
import javax.persistence.UniqueConstraint;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 团建费申请记录（按人按月拆分）
 * 来源：钉钉团建费申请审批（processCode=PROC-E8B8B597-C328-457D-8AD5-4BA0195DD59E）
 * 最终数据格式：userName/emplId/filingDate("yyyy-MM")/amount
 * @Author yangshihao
 * @Date 2026/9/28
 */
@Entity
@Table(name = "attendance_team_building_expense",
        uniqueConstraints = @UniqueConstraint(columnNames = {"process_instance_id", "ding_user_id", "filing_date"}))
@Data
public class AttendanceTeamBuildingExpense {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 审批实例ID（与dingUserId、filingDate组合唯一，upsert依据） */
    @Column(name = "process_instance_id", length = 64)
    private String processInstanceId;

    /** 团建费归属月份，格式yyyy-MM，如2026-01 */
    @Column(name = "filing_date", length = 7)
    private String filingDate;

    /** 参加人钉钉userId（表单「参加人员姓名」extendValue里的emplId） */
    @Column(name = "ding_user_id", length = 64)
    private String dingUserId;

    /** 参加人姓名 */
    @Column(name = "username", length = 64)
    private String username;

    /** 该月团建金额（元） */
    @Column(name = "amount", precision = 12, scale = 2)
    private BigDecimal amount;

    /** 部门id（来源：审批表单「申请部门」/「参加人员部门」的钉钉部门id） */
    @Column(name = "dept_id", length = 64)
    private String deptId;

    @Column(name = "create_time")
    private LocalDateTime createTime;

    @Column(name = "update_time")
    private LocalDateTime updateTime;

}
