package com.cyanrocks.boilerplate.utils;

import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.aliyun.dysmsapi20170525.models.SendSmsResponse;
import com.aliyun.tea.TeaException;
import com.cyanrocks.boilerplate.config.SmsConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import com.aliyun.teaopenapi.models.Config;
import com.aliyun.dysmsapi20170525.Client;
import com.aliyun.dysmsapi20170525.models.SendSmsRequest;

/**
 * @Author wjq
 * @Date 2024/8/16 12:06
 */
@Component
public class SmsUtils {

    private static final Logger LOG = LoggerFactory.getLogger(SmsUtils.class);

    @Autowired
    private SmsConfig smsConfig;

    public void sentSmsCode(String phoneNumber, String content) {
        //初始化账号Client
        Config config = new Config().setAccessKeyId(smsConfig.getAccessKeyId()).setAccessKeySecret(smsConfig.getAccessKeySecret());
        // Endpoint 请参考 https://api.aliyun.com/product/Dysmsapi
        config.endpoint = smsConfig.getEndpoint();

        try {
            JSONObject param = new JSONObject();
            param.put("code", content);
            Client client = new Client(config);
            SendSmsRequest sendSmsRequest = new SendSmsRequest().setPhoneNumbers(phoneNumber).setSignName(smsConfig.getSignName())
                    .setTemplateCode(smsConfig.getTemplateCode()).setTemplateParam(JSONUtil.toJsonStr(param));
            // 复制代码运行请自行打印 API 的返回值
            SendSmsResponse response = client.sendSmsWithOptions(sendSmsRequest, new com.aliyun.teautil.models.RuntimeOptions());
//            System.out.println(response);
            LOG.info("发送短信验证码响应: {}", response);
        } catch (TeaException error) {
            // 错误 message
//            System.out.println(error.getMessage());
            // 诊断地址
//            System.out.println(error.getData().get("Recommend"));
            LOG.error("发送短信验证码失败: {}, recommend={}", error.getMessage(), error.getData().get("Recommend"));
        } catch (Exception _error) {
            TeaException error = new TeaException(_error.getMessage(), _error);
            // 错误 message
//            System.out.println(error.getMessage());
            // 诊断地址
//            System.out.println(error.getData().get("Recommend"));
            LOG.error("发送短信验证码异常: {}, recommend={}", error.getMessage(), error.getData().get("Recommend"));
        }
    }

    public void sentSmsPm(String phoneNumber, String content) {
        //初始化账号Client
        Config config = new Config().setAccessKeyId(smsConfig.getAccessKeyId()).setAccessKeySecret(smsConfig.getAccessKeySecret());
        // Endpoint 请参考 https://api.aliyun.com/product/Dysmsapi
        config.endpoint = smsConfig.getEndpoint();

        try {
            JSONObject param = new JSONObject();
            param.put("content", content);
            Client client = new Client(config);
            SendSmsRequest sendSmsRequest = new SendSmsRequest().setPhoneNumbers(phoneNumber).setSignName(smsConfig.getSignName())
                    .setTemplateCode(smsConfig.getPmCode()).setTemplateParam(JSONUtil.toJsonStr(param));
            // 复制代码运行请自行打印 API 的返回值
            SendSmsResponse response = client.sendSmsWithOptions(sendSmsRequest, new com.aliyun.teautil.models.RuntimeOptions());
//            System.out.println(response);
            LOG.info("发送绩效短信响应: {}", response);
        } catch (TeaException error) {
            // 错误 message
//            System.out.println(error.getMessage());
            // 诊断地址
//            System.out.println(error.getData().get("Recommend"));
            LOG.error("发送绩效短信失败: {}, recommend={}", error.getMessage(), error.getData().get("Recommend"));
        } catch (Exception _error) {
            TeaException error = new TeaException(_error.getMessage(), _error);
            // 错误 message
//            System.out.println(error.getMessage());
            // 诊断地址
//            System.out.println(error.getData().get("Recommend"));
            LOG.error("发送绩效短信异常: {}, recommend={}", error.getMessage(), error.getData().get("Recommend"));
        }
    }

}
