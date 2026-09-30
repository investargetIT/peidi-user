package com.cyanrocks.boilerplate.service;

import cn.hutool.core.collection.CollectionUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.cyanrocks.boilerplate.dao.entity.AttendanceTeamBuildingExpense;
import com.cyanrocks.boilerplate.dao.entity.User;
import com.cyanrocks.boilerplate.dao.mapper.AttendanceTeamBuildingExpenseMapper;
import com.cyanrocks.boilerplate.dao.mapper.UserMapper;
import com.cyanrocks.boilerplate.utils.DingTalkRobotUtils;
import com.cyanrocks.boilerplate.utils.DingUtils;
import com.cyanrocks.boilerplate.utils.http.HttpClientService;
import com.cyanrocks.boilerplate.utils.http.HttpResponseContent;
import com.cyanrocks.boilerplate.utils.http.HttpTimeoutConfig;
import com.cyanrocks.boilerplate.utils.http.HttpUtils;
import com.cyanrocks.boilerplate.vo.dto.AttendanceTeamBuildingExpenseDTO;
import com.cyanrocks.boilerplate.vo.response.TeamBuildingExpenseVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import javax.annotation.PostConstruct;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 团建费申请同步业务类（逻辑同加班审批）
 * 拉取钉钉「团建费申请」审批（COMPLETED且agree），取出「参加人员信息」TableField的value字符串，
 * 交给 {@link #parseTableValue(String)} 解析为 userName/emplId/filingDate("yyyy-MM")/amount 列表后，
 * 按 实例ID+人+月 upsert落库
 * <p>
 * 解析由大模型完成：注入 prompt/resolver.txt 提示词，调用阿里云百炼兼容模式（OpenAI协议）接口
 * @Author yangshihao
 * @Date 2026/9/28
 */
@Service
public class AttendanceTeamBuildingExpenseService {

    private static final Logger LOG = LoggerFactory.getLogger(AttendanceTeamBuildingExpenseService.class);

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    /** 表单「参加人员信息」TableField组件名 */
    private static final String TABLE_FIELD_NAME = "参加人员信息";

    /** 团建费申请审批模板code（团建经费采集文档20260917.md） */
    @Value("${attendance.teambuilding.process-code:PROC-E8B8B597-C328-457D-8AD5-4BA0195DD59E}")
    private String TEAM_BUILDING_PROCESS_CODE;

    /** LLM接口地址（OpenAI兼容模式chat completions） */
    @Value("${llm.base-url:https://token-plan.cn-beijing.maas.aliyuncs.com/compatible-mode/v1}")
    private String LLM_BASE_URL;

    /** LLM模型名 */
    @Value("${llm.model:qwen3.8-flash}")
    private String LLM_MODEL;

    /** LLM API Key */
    @Value("${llm.api-key:}")
    private String LLM_API_KEY;

    /** 提示词文件路径（classpath），含 {{JSON数据}} 占位符 */
    @Value("${llm.prompt-path:prompt/resolver.txt}")
    private String LLM_PROMPT_PATH;

    /** LLM单次调用超时时间（毫秒） */
    @Value("${llm.timeout-ms:60000}")
    private long LLM_TIMEOUT_MS;

    /** LLM最大输出token数（按人×月拆分后行数多，输出可达数千token） */
    @Value("${llm.max-tokens:8192}")
    private int LLM_MAX_TOKENS;

    /** 解析失败通知的钉钉机器人webhook accessToken */
    @Value("${attendance.teambuilding.notify.access-token:c1c23797cab92b4e92f2d57293fa334b5e31d390a7ae7e84f6a9670ede05e00c}")
    private String NOTIFY_ACCESS_TOKEN;

    /** 提示词模板（启动时加载一次） */
    private String promptTemplate;

    @Autowired
    private AttendanceTeamBuildingExpenseMapper teamBuildingExpenseMapper;
    @Autowired
    private HttpClientService httpClientService;
    @Autowired
    private DingUtils dingUtils;
    @Autowired
    private DingTalkRobotUtils dingTalkRobotUtils;
    @Autowired
    private UserMapper userMapper;

    /**
     * 启动时加载提示词模板（注入失败不阻断启动，解析时再报错）
     * 兼容处理：IDEA增量构建可能只清理test-classes导致classpath根找不到资源，
     * ClassPathResource找不到时回退到 classes 目录加载
     */
    @PostConstruct
    public void loadPromptTemplate() {
        promptTemplate = loadPromptText();
        if (null != promptTemplate) {
            LOG.info("团建费月份解析提示词加载成功: {}, 长度={}", LLM_PROMPT_PATH, promptTemplate.length());
        } else {
            LOG.error("团建费月份解析提示词加载失败: {} (classpath与classes目录均未找到)", LLM_PROMPT_PATH);
        }
    }

    /**
     * 依次尝试classpath、classes目录加载提示词文件
     */
    private String loadPromptText() {
        // 1. 标准classpath加载
        try (InputStream in = new ClassPathResource(LLM_PROMPT_PATH).getInputStream()) {
            return cn.hutool.core.io.IoUtil.read(in, StandardCharsets.UTF_8);
        } catch (Exception ignore) {
            // 继续2
        }
        // 2. 回退：target/classes目录直接读文件（应对test-classes资源被IDEA清理的场景）
        try (InputStream in = new java.io.FileInputStream("target/classes/" + LLM_PROMPT_PATH)) {
            return cn.hutool.core.io.IoUtil.read(in, StandardCharsets.UTF_8);
        } catch (Exception ignore) {
            // 全部失败
        }
        return null;
    }

    /**
     * 同步指定时间范围内发起的已完成团建费审批
     * 注意：ListProcessInstanceIds的时间过滤维度是「审批发起时间」，不是活动时间
     * @param startDate 起始日期（含），按审批发起时间
     * @param endDate 结束日期（含），按审批发起时间
     * @return 本次新增/更新的记录条数
     */
    public int syncAttendanceTeamBuildingExpenses(LocalDate startDate, LocalDate endDate) {
        long startTimeMilli = startDate.atStartOfDay(ZONE).toInstant().toEpochMilli();
        long endTimeMilli = endDate.plusDays(1).atStartOfDay(ZONE).toInstant().toEpochMilli() - 1;
        List<String> instanceIds = dingUtils.getProcessInstanceIds(startTimeMilli, endTimeMilli, TEAM_BUILDING_PROCESS_CODE);
        if (null == instanceIds) {
            LOG.error("团建费审批同步失败: 获取审批实例ID列表失败, {} ~ {}", startDate, endDate);
            return 0;
        }
        int count = 0;
        // 解析失败（返回0行）的审批实例，同步结束后推送钉钉机器人告警
        List<String> failedInstanceIds = new ArrayList<>();
        for (String instanceId : instanceIds) {
            try {
                int rows = upsertExpense(instanceId);
                if (rows <= 0) {
                    failedInstanceIds.add(instanceId);
                }
                count += rows;
            } catch (Exception e) {
                LOG.error("团建费审批入库异常: processInstanceId={}, 原因: {}", instanceId, e.getMessage());
                failedInstanceIds.add(instanceId);
            }
        }
        LOG.info("团建费审批同步完成: {} ~ {}, 实例数={}, 入库行数={}, 解析失败实例数={}",
                startDate, endDate, instanceIds.size(), count, failedInstanceIds.size());
        notifyFailedInstances(startDate, endDate, failedInstanceIds);
        return count;
    }

    /**
     * 解析失败的审批实例ID推送到钉钉机器人告警
     * 机器人安全设置为「自定义关键词」时消息需包含关键词，告警文案已含「团建」
     * @param failedInstanceIds 解析失败的审批实例ID列表
     */
    private void notifyFailedInstances(LocalDate startDate, LocalDate endDate, List<String> failedInstanceIds) {
        if (CollectionUtil.isEmpty(failedInstanceIds) || StrUtil.isBlank(NOTIFY_ACCESS_TOKEN)) {
            return;
        }
        StringBuilder content = new StringBuilder();
        content.append("团建费审批同步告警：").append(startDate).append("~").append(endDate)
                .append(" 有 ").append(failedInstanceIds.size()).append(" 条审批解析失败，请检查：");
        for (String instanceId : failedInstanceIds) {
            content.append("\n- ").append(instanceId);
        }
        boolean success = dingTalkRobotUtils.sendText(NOTIFY_ACCESS_TOKEN, content.toString());
        if (success) {
            LOG.info("团建费解析失败告警推送成功: 失败实例数={}", failedInstanceIds.size());
        } else {
            LOG.error("团建费解析失败告警推送失败: 失败实例数={}", failedInstanceIds.size());
        }
    }

    /**
     * 按审批实例ID列表补充同步（用于个别实例修复/补数，不走日期窗口）
     * @param processInstanceIds 审批实例ID列表
     * @return 入库总行数
     */
    public int syncByInstanceIds(List<String> processInstanceIds) {
        if (CollectionUtil.isEmpty(processInstanceIds)) {
            return 0;
        }
        int count = 0;
        List<String> failedInstanceIds = new ArrayList<>();
        for (String instanceId : processInstanceIds) {
            try {
                int rows = upsertExpense(instanceId);
                if (rows <= 0) {
                    failedInstanceIds.add(instanceId);
                }
                count += rows;
            } catch (Exception e) {
                LOG.error("团建费审批补数入库异常: processInstanceId={}, 原因: {}", instanceId, e.getMessage());
                failedInstanceIds.add(instanceId);
            }
        }
        LOG.info("团建费审批补数完成: 实例数={}, 入库行数={}, 失败实例数={}",
                processInstanceIds.size(), count, failedInstanceIds.size());
        notifyFailedInstances(LocalDate.now(), LocalDate.now(), failedInstanceIds);
        return count;
    }

    /**
     * 单条团建费审批入库：
     * 1. 取「参加人员信息」TableField的value字符串
     * 2. 交给 {@link #parseTableValue(String)} 解析为最终数据（语义月份理解由LLM完成）
     * 3. 按 实例ID+人+月 upsert落库
     * @return 入库行数
     */
    private int upsertExpense(String processInstanceId) {
        JSONObject detail = dingUtils.getProcessInstanceDetail(processInstanceId);
        if (null == detail) {
            LOG.warn("获取团建费审批详情失败: processInstanceId={}", processInstanceId);
            return 0;
        }
        // COMPLETED包含"拒绝"结果，被拒的团建费申请无效，不入库
        if (!"agree".equalsIgnoreCase(detail.getStr("result"))) {
            LOG.info("团建费审批未通过，跳过: processInstanceId={}, result={}", processInstanceId, detail.getStr("result"));
            return 0;
        }
        JSONArray components = detail.getJSONArray("formComponentValues");
        if (null == components || components.isEmpty()) {
            LOG.warn("团建费审批表单为空: processInstanceId={}", processInstanceId);
            return 0;
        }
        // 找到「参加人员信息」TableField，取value字符串交给解析；同时提取表级「申请部门」id作为兜底
        String tableValue = null;
        String fallbackDeptId = null;
        for (Object obj : components) {
            JSONObject component = (JSONObject) obj;
            if ("TableField".equals(component.getStr("componentType"))
                    && TABLE_FIELD_NAME.equals(component.getStr("name"))) {
                tableValue = component.getStr("value");
            } else if ("DepartmentField".equals(component.getStr("componentType"))
                    && "申请部门".equals(component.getStr("name"))) {
                fallbackDeptId = extractDeptIdFromExtValue(component.getStr("extValue"));
            }
        }
        if (StrUtil.isBlank(tableValue)) {
            LOG.warn("团建费审批缺少「参加人员信息」表格或内容为空，跳过: processInstanceId={}", processInstanceId);
            return 0;
        }
        // 行级部门id映射：按emplId与姓名双维度（LLM可能改写emplId前导0，姓名匹配兜底），结构化提取不依赖LLM
        Map<String, String> rowDeptIdMap = extractRowDeptIds(tableValue);
        Map<String, String> rowDeptIdByName = extractRowDeptIdsByName(tableValue);
        LOG.info("团建费审批部门id提取: processInstanceId={}, 行级id映射数={}, 行级姓名映射数={}, 表级兜底deptId={}",
                processInstanceId, rowDeptIdMap.size(), rowDeptIdByName.size(), fallbackDeptId);
        List<AttendanceTeamBuildingExpenseDTO> expenseList = parseTableValue(tableValue);
        if (CollectionUtil.isEmpty(expenseList)) {
            LOG.warn("团建费审批解析结果为空，跳过: processInstanceId={}", processInstanceId);
            return 0;
        }
        int count = 0;
        int fromEmplId = 0, fromName = 0, fromFallback = 0, missing = 0;
        for (AttendanceTeamBuildingExpenseDTO dto : expenseList) {
            // 部门id三级匹配：行级emplId → 行级姓名 → 表级「申请部门」兜底
            String deptId = StrUtil.isBlank(dto.getEmplId()) ? null : rowDeptIdMap.get(dto.getEmplId());
            if (StrUtil.isNotBlank(deptId)) {
                fromEmplId++;
            } else {
                deptId = rowDeptIdByName.get(dto.getUserName());
                if (StrUtil.isNotBlank(deptId)) {
                    fromName++;
                } else {
                    deptId = fallbackDeptId;
                    if (StrUtil.isNotBlank(deptId)) {
                        fromFallback++;
                    } else {
                        missing++;
                        LOG.warn("团建费审批行未匹配到部门id: processInstanceId={}, emplId={}, name={}",
                                processInstanceId, dto.getEmplId(), dto.getUserName());
                    }
                }
            }
            dto.setDeptId(deptId);
            upsertOne(processInstanceId, dto);
            count++;
        }
        LOG.info("团建费审批部门id匹配完成: processInstanceId={}, 行数={}, 来源统计: emplId匹配={}, 姓名匹配={}, 表级兜底={}, 未匹配={}",
                processInstanceId, count, fromEmplId, fromName, fromFallback, missing);
        return count;
    }

    /**
     * 从DepartmentField组件的extValue JSON数组提取部门id（itemId）
     * 格式：[{"deptName":"京东业务单元","itemId":"854710068",...}]
     */
    private String extractDeptIdFromExtValue(String extValue) {
        if (StrUtil.isBlank(extValue)) {
            return null;
        }
        try {
            JSONArray arr = cn.hutool.json.JSONUtil.parseArray(extValue);
            if (!arr.isEmpty()) {
                JSONObject dept = arr.getJSONObject(0);
                return dept.getStr("itemId");
            }
        } catch (Exception e) {
            LOG.warn("解析部门extValue失败: {}", extValue);
        }
        return null;
    }

    /**
     * 从「参加人员信息」表格value提取行级部门id映射（emplId -> itemId）
     * 行内「参加人员部门」控件的部门id在 extendValue[0].itemId（数组），部分表单版本在 extValue（字符串），两者都兼容
     */
    private Map<String, String> extractRowDeptIds(String tableValue) {
        Map<String, String> map = new HashMap<>();
        try {
            JSONArray tableRows = cn.hutool.json.JSONUtil.parseArray(tableValue);
            for (Object obj : tableRows) {
                JSONObject row = (JSONObject) obj;
                JSONArray rowValue = row.getJSONArray("rowValue");
                if (null == rowValue) {
                    continue;
                }
                String emplId = null;
                String deptId = null;
                for (Object o : rowValue) {
                    JSONObject cell = (JSONObject) o;
                    String label = cell.getStr("label");
                    if ("参加人员姓名".equals(label)) {
                        JSONArray ev = cell.getJSONArray("extendValue");
                        if (null != ev && !ev.isEmpty()) {
                            emplId = ev.getJSONObject(0).getStr("emplId");
                        }
                    } else if ("参加人员部门".equals(label)) {
                        // 优先extendValue数组（新版表单），兜底extValue字符串（旧版表单）
                        JSONArray ev = cell.getJSONArray("extendValue");
                        if (null != ev && !ev.isEmpty()) {
                            deptId = ev.getJSONObject(0).getStr("itemId");
                        }
                        if (StrUtil.isBlank(deptId)) {
                            deptId = extractDeptIdFromExtValue(cell.getStr("extValue"));
                        }
                    }
                }
                if (StrUtil.isNotBlank(emplId) && StrUtil.isNotBlank(deptId)) {
                    map.put(emplId, deptId);
                }
            }
        } catch (Exception e) {
            LOG.warn("解析参加人员行级部门失败: {}", e.getMessage());
        }
        return map;
    }

    /**
     * 从「参加人员信息」表格value提取行级部门id映射（姓名 -> itemId）
     * 兜底用：LLM输出的emplId可能与表单原始值不一致（前导0被改写等），姓名维度可靠性更高
     */
    private Map<String, String> extractRowDeptIdsByName(String tableValue) {
        Map<String, String> map = new HashMap<>();
        try {
            JSONArray tableRows = cn.hutool.json.JSONUtil.parseArray(tableValue);
            for (Object obj : tableRows) {
                JSONObject row = (JSONObject) obj;
                JSONArray rowValue = row.getJSONArray("rowValue");
                if (null == rowValue) {
                    continue;
                }
                String name = null;
                String deptId = null;
                for (Object o : rowValue) {
                    JSONObject cell = (JSONObject) o;
                    String label = cell.getStr("label");
                    if ("参加人员姓名".equals(label)) {
                        name = cell.getStr("value");
                        JSONArray ev = cell.getJSONArray("extendValue");
                        if (null != ev && !ev.isEmpty()) {
                            name = StrUtil.blankToDefault(ev.getJSONObject(0).getStr("name"), name);
                        }
                    } else if ("参加人员部门".equals(label)) {
                        JSONArray ev = cell.getJSONArray("extendValue");
                        if (null != ev && !ev.isEmpty()) {
                            deptId = ev.getJSONObject(0).getStr("itemId");
                        }
                        if (StrUtil.isBlank(deptId)) {
                            deptId = extractDeptIdFromExtValue(cell.getStr("extValue"));
                        }
                    }
                }
                if (StrUtil.isNotBlank(name) && StrUtil.isNotBlank(deptId)) {
                    map.put(name, deptId);
                }
            }
        } catch (Exception e) {
            LOG.warn("解析参加人员行级部门(姓名维度)失败: {}", e.getMessage());
        }
        return map;
    }

    /**
     * 解析「参加人员信息」TableField的value字符串为最终数据
     * 实现：将value字符串填入 prompt/resolver.txt 提示词模板，调用LLM按"人员+月份"拆分并输出JSON数组
     * @param tableValue value原始字符串
     * @return 最终数据列表（userName/emplId/filingDate("yyyy-MM")/amount），解析失败返回空列表
     */
    public List<AttendanceTeamBuildingExpenseDTO> parseTableValue(String tableValue) {
        if (StrUtil.isBlank(tableValue)) {
            return new ArrayList<>();
        }
        String content = callLlm(tableValue);
        if (StrUtil.isBlank(content)) {
            LOG.warn("LLM返回内容为空");
            return new ArrayList<>();
        }
        List<AttendanceTeamBuildingExpenseDTO> result = parseLlmContent(content);
        if (result.isEmpty()) {
            // 解析失败时打印原始返回，便于排查模型输出格式问题
            LOG.warn("LLM原始返回解析结果为空, 内容前2000字符: {}", StrUtil.subPre(content, 2000));
        }
        return result;
    }

    /**
     * 组装提示词并调用LLM
     * @param tableValue 表单value字符串
     * @return 模型回复的content文本，调用失败返回null
     */
    private String callLlm(String tableValue) {
        if (null == promptTemplate) {
            LOG.error("提示词模板未加载，无法解析");
            return null;
        }
        if (StrUtil.isBlank(LLM_API_KEY)) {
            LOG.error("LLM API Key未配置(llm.api-key)");
            return null;
        }
        String prompt = promptTemplate.replace("{{json}}", tableValue);
        // OpenAI兼容模式 /chat/completions 请求体
        JSONObject requestBody = new JSONObject();
        requestBody.set("model", LLM_MODEL);
        requestBody.set("temperature", 0);
        requestBody.set("stream", false);
        // 输出上限：多人多月时JSON可达数千token，默认值(2048)会截断导致解析失败
        requestBody.set("max_tokens", LLM_MAX_TOKENS);
        // qwen3系列混合推理模型：非流式调用必须关闭思考模式，否则content可能为空
        requestBody.set("extra_body", new JSONObject().set("enable_thinking", false));

        JSONArray messages = new JSONArray();
        JSONObject message = new JSONObject();
        message.set("role", "user");
        message.set("content", prompt);
        messages.add(message);
        requestBody.set("messages", messages);

        try {
            String url = LLM_BASE_URL + "/chat/completions";
            java.util.Map<String, String> headers = new java.util.HashMap<>();
            headers.put("Authorization", "Bearer " + LLM_API_KEY);
            HttpResponseContent response = httpClientService.doPost(url, headers, requestBody.toString(),
                    HttpUtils.initHttpClientContext(null, new HttpTimeoutConfig((int) LLM_TIMEOUT_MS)));
            if (200 != response.getStatusCode()) {
                LOG.error("LLM调用HTTP错误: status={}, body={}", response.getStatusCode(),
                        StrUtil.subPre(response.getContent(), 1000));
                return null;
            }
            JSONObject respJson = new JSONObject(response.getContent());
            JSONArray choices = respJson.getJSONArray("choices");
            if (null == choices || choices.isEmpty()) {
                LOG.error("LLM返回choices为空: {}", StrUtil.subPre(response.getContent(), 1000));
                return null;
            }
            JSONObject respMessage = choices.getJSONObject(0).getJSONObject("message");
            String content = respMessage.getStr("content");
            if (StrUtil.isBlank(content) && StrUtil.isNotBlank(respMessage.getStr("reasoning_content"))) {
                // qwen3思考模式泄漏：内容全在reasoning_content里，content为空
                LOG.error("LLM返回content为空但reasoning_content有内容(qwen3思考模式未关闭): 前500字={}",
                        StrUtil.subPre(respMessage.getStr("reasoning_content"), 500));
            }
            return content;
        } catch (Exception e) {
            LOG.error("LLM调用异常: {}", e.getMessage());
            return null;
        }
    }

    /**
     * 解析LLM回复文本为人级列表并按月展开为DTO
     * LLM输出紧凑格式（每人一个元素，months为数组），金额分摊由本方法确定性完成：
     * 每月金额=总金额÷月数（向下保留2位），除不尽的余数记到最后一月，保证合计=总金额
     * 容错：剥离Markdown代码块标记、截取首个'['到末个']'、截断抢救完整行
     */
    private List<AttendanceTeamBuildingExpenseDTO> parseLlmContent(String content) {
        List<AttendanceTeamBuildingExpenseDTO> result = new ArrayList<>();
        String text = content.trim();
        // 剥离```json ... ```代码块标记
        if (text.contains("```")) {
            text = text.replaceAll("```(json)?", "").trim();
        }
        // 截取首个'['到末个']'
        int start = text.indexOf('[');
        int end = text.lastIndexOf(']');
        if (start < 0 || end <= start) {
            LOG.warn("LLM回复中未找到JSON数组: {}", content);
            return result;
        }
        String jsonArrayText = text.substring(start, end + 1);
        // 截断容错：JSON可能因max_tokens耗尽被截断（末尾缺]），截取首个'['到其后最后一个'}'
        String parseText = jsonArrayText;
        if (!jsonArrayText.trim().endsWith("]")) {
            int lastBrace = jsonArrayText.lastIndexOf('}');
            if (lastBrace > 0) {
                parseText = jsonArrayText.substring(0, lastBrace + 1) + "]";
                LOG.warn("LLM输出JSON疑似被截断(末尾无])，截断容错保留完整行: 原始长度={}", jsonArrayText.length());
            }
        }
        try {
            JSONArray arr = cn.hutool.json.JSONUtil.parseArray(parseText);
            for (Object obj : arr) {
                JSONObject item = (JSONObject) obj;
                String userName = item.getStr("userName");
                String emplId = item.getStr("emplId");
                BigDecimal totalAmount = item.getStr("amount") == null ? null : new BigDecimal(item.getStr("amount"));
                JSONArray monthsArr = item.getJSONArray("months");
                if (StrUtil.isBlank(userName) || null == totalAmount
                        || null == monthsArr || monthsArr.isEmpty()) {
                    LOG.warn("LLM输出项缺少必要字段，跳过: {}", item);
                    continue;
                }
                // months去重、校验格式（yyyy-MM）并按升序排列
                List<String> months = new ArrayList<>();
                for (Object m : monthsArr) {
                    String month = (String) m;
                    if (StrUtil.isNotBlank(month) && month.matches("\\d{4}-\\d{2}") && !months.contains(month)) {
                        months.add(month);
                    }
                }
                if (months.isEmpty()) {
                    LOG.warn("LLM输出项months无效，跳过: {}", item);
                    continue;
                }
                java.util.Collections.sort(months);
                // 金额按月分摊：向下保留2位，余数记到最后一月，保证合计=总金额
                BigDecimal perMonth = totalAmount.divide(BigDecimal.valueOf(months.size()), 2, BigDecimal.ROUND_DOWN);
                BigDecimal lastMonthAmount = totalAmount.subtract(
                        perMonth.multiply(BigDecimal.valueOf(months.size() - 1)));
                for (int i = 0; i < months.size(); i++) {
                    AttendanceTeamBuildingExpenseDTO dto = new AttendanceTeamBuildingExpenseDTO();
                    dto.setUserName(userName);
                    dto.setEmplId(emplId);
                    dto.setFilingDate(months.get(i));
                    dto.setAmount(i == months.size() - 1 ? lastMonthAmount : perMonth);
                    result.add(dto);
                }
            }
        } catch (Exception e) {
            LOG.error("解析LLM回复JSON失败: {}, 原因: {}", StrUtil.subPre(parseText, 500), e.getMessage());
        }
        return result;
    }

    /**
     * 单行upsert：按 审批实例ID + 钉钉userId + filingDate 组合判断新增或更新
     * emplId为null时（LLM未输出人员ID），按 filingDate 匹配且 dingUserId IS NULL
     */
    private void upsertOne(String processInstanceId, AttendanceTeamBuildingExpenseDTO dto) {
        LocalDateTime now = LocalDateTime.now();
        String dingUserId = dto.getEmplId();
        String filingDate = dto.getFilingDate();
        AttendanceTeamBuildingExpense existing = teamBuildingExpenseMapper.selectOne(
                Wrappers.<AttendanceTeamBuildingExpense>lambdaQuery()
                        .eq(AttendanceTeamBuildingExpense::getProcessInstanceId, processInstanceId)
                        .eq(dingUserId != null, AttendanceTeamBuildingExpense::getDingUserId, dingUserId)
                        .isNull(dingUserId == null, AttendanceTeamBuildingExpense::getDingUserId)
                        .eq(AttendanceTeamBuildingExpense::getFilingDate, filingDate));
        AttendanceTeamBuildingExpense entity;
        if (null == existing) {
            entity = new AttendanceTeamBuildingExpense();
            entity.setProcessInstanceId(processInstanceId);
            entity.setDingUserId(dingUserId);
            entity.setCreateTime(now);
        } else {
            entity = existing;
        }
        entity.setUsername(dto.getUserName());
        entity.setFilingDate(filingDate);
        entity.setAmount(dto.getAmount());
        entity.setDeptId(dto.getDeptId());
        entity.setUpdateTime(now);
        if (null == existing) {
            teamBuildingExpenseMapper.insert(entity);
        } else {
            teamBuildingExpenseMapper.updateById(entity);
        }
    }

    /**
     * 查询指定年份的团建费归属人员及月份列表（按人聚合）
     * @param year 年份，如2026
     * @return 按人聚合的列表（userName/userId/filingDates），userId通过ding_user_id关联user表ding_id获取
     */
    public List<TeamBuildingExpenseVO> listByYear(int year) {
        // filingDate格式yyyy-MM，前缀匹配年份
        List<AttendanceTeamBuildingExpense> records = teamBuildingExpenseMapper.selectList(
                Wrappers.<AttendanceTeamBuildingExpense>lambdaQuery()
                        .likeRight(AttendanceTeamBuildingExpense::getFilingDate, year + "-")
                        .orderByAsc(AttendanceTeamBuildingExpense::getFilingDate));
        if (CollectionUtil.isEmpty(records)) {
            return new ArrayList<>();
        }
        // 钉钉userId -> 系统用户ID映射（user表ding_id关联）
        Map<String, Long> dingIdToUserId = new HashMap<>();
        List<String> dingUserIds = new ArrayList<>();
        for (AttendanceTeamBuildingExpense record : records) {
            if (StrUtil.isNotBlank(record.getDingUserId())) {
                dingUserIds.add(record.getDingUserId());
            }
        }
        if (!dingUserIds.isEmpty()) {
            List<User> users = userMapper.selectList(
                    Wrappers.<User>lambdaQuery().in(User::getDingId, dingUserIds));
            for (User user : users) {
                dingIdToUserId.put(user.getDingId(), user.getId());
            }
        }
        // 按人聚合（同姓名不同钉钉ID视为不同人，按dingUserId分组；dingUserId为空的按姓名分组）
        Map<String, TeamBuildingExpenseVO> grouped = new LinkedHashMap<>();
        for (AttendanceTeamBuildingExpense record : records) {
            String key = StrUtil.isNotBlank(record.getDingUserId())
                    ? "d:" + record.getDingUserId() : "n:" + record.getUsername();
            TeamBuildingExpenseVO vo = grouped.get(key);
            if (null == vo) {
                vo = new TeamBuildingExpenseVO();
                vo.setUserName(record.getUsername());
                vo.setUserId(dingIdToUserId.get(record.getDingUserId()));
                vo.setDeptId(record.getDeptId());
                vo.setFilingDates(new ArrayList<>());
                grouped.put(key, vo);
            }
            if (StrUtil.isNotBlank(record.getFilingDate()) && !vo.getFilingDates().contains(record.getFilingDate())) {
                vo.getFilingDates().add(record.getFilingDate());
            }
        }
        return new ArrayList<>(grouped.values());
    }
}
