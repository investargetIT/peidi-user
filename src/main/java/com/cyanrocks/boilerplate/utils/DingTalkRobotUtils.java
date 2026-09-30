package com.cyanrocks.boilerplate.utils;

import cn.hutool.json.JSONObject;
import com.cyanrocks.boilerplate.utils.http.HttpClientService;
import com.cyanrocks.boilerplate.utils.http.HttpResponseContent;
import com.cyanrocks.boilerplate.utils.http.HttpTimeoutConfig;
import com.cyanrocks.boilerplate.utils.http.HttpUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 钉钉群机器人通知工具类
 * 通过自定义机器人webhook发送文本消息
 * webhook获取方式：钉钉群设置 -> 智能群助手 -> 添加机器人（自定义） -> 复制webhook
 * 注意机器人安全设置：
 * - 自定义关键词：消息content需包含关键词
 * - IP白名单：需将服务器出口IP加入白名单
 * @Author yangshihao
 * @Date 2026/9/29
 */
@Component
public class DingTalkRobotUtils {

    private static final Logger LOG = LoggerFactory.getLogger(DingTalkRobotUtils.class);

    private static final String ROBOT_SEND_URL = "https://oapi.dingtalk.com/robot/send?access_token=";

    @Autowired
    private HttpClientService httpClientService;

    /**
     * 发送文本消息
     * @param accessToken 机器人webhook的accessToken（webhook地址access_token=后面的部分）
     * @param content 消息内容（机器人安全设置为自定义关键词时，需包含关键词）
     * @return true=推送成功(errcode=0)
     */
    public boolean sendText(String accessToken, String content) {
        if (null == accessToken || accessToken.trim().isEmpty()) {
            LOG.warn("钉钉机器人推送跳过: accessToken为空");
            return false;
        }
        JSONObject body = new JSONObject();
        body.set("msgtype", "text");
        JSONObject text = new JSONObject();
        text.set("content", content);
        body.set("text", text);
        return doPost(accessToken, body);
    }

    /**
     * 发送Markdown消息
     * @param accessToken 机器人webhook的accessToken
     * @param title 消息标题（会话列表展示）
     * @param markdown markdown正文
     * @return true=推送成功(errcode=0)
     */
    public boolean sendMarkdown(String accessToken, String title, String markdown) {
        if (null == accessToken || accessToken.trim().isEmpty()) {
            LOG.warn("钉钉机器人推送跳过: accessToken为空");
            return false;
        }
        JSONObject body = new JSONObject();
        body.set("msgtype", "markdown");
        JSONObject md = new JSONObject();
        md.set("title", title);
        md.set("text", markdown);
        body.set("markdown", md);
        return doPost(accessToken, body);
    }

    /**
     * 发送@特定人的文本消息
     * @param accessToken 机器人webhook的accessToken
     * @param content 消息内容
     * @param atMobiles 被@人的手机号列表（content内需包含"@手机号"才会真正@到）
     * @return true=推送成功(errcode=0)
     */
    public boolean sendTextWithAt(String accessToken, String content, List<String> atMobiles) {
        if (null == accessToken || accessToken.trim().isEmpty()) {
            LOG.warn("钉钉机器人推送跳过: accessToken为空");
            return false;
        }
        JSONObject body = new JSONObject();
        body.set("msgtype", "text");
        JSONObject text = new JSONObject();
        text.set("content", content);
        body.set("text", text);
        if (null != atMobiles && !atMobiles.isEmpty()) {
            JSONObject at = new JSONObject();
            at.set("atMobiles", atMobiles);
            body.set("at", at);
        }
        return doPost(accessToken, body);
    }

    /**
     * 实际推送
     */
    private boolean doPost(String accessToken, JSONObject body) {
        try {
            String url = ROBOT_SEND_URL + accessToken;
            HttpResponseContent response = httpClientService.doPost(url, null, body.toString(),
                    HttpUtils.initHttpClientContext(null, new HttpTimeoutConfig(10000)));
            JSONObject respJson = new JSONObject(response.getContent());
            if (200 == response.getStatusCode() && Integer.valueOf(0).equals(respJson.getInt("errcode"))) {
                return true;
            }
            // errcode=310000通常是关键词/加签校验失败， errmsg会带具体原因
            LOG.error("钉钉机器人推送失败: status={}, resp={}", response.getStatusCode(), response.getContent());
            return false;
        } catch (Exception e) {
            LOG.error("钉钉机器人推送异常: {}", e.getMessage());
            return false;
        }
    }
}
