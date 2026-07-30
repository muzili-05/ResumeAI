package com.resumeai.modelgateway;

import java.util.Optional;

/**
 * A6 模型网关入口。
 *
 * <p>业务服务只依赖这个接口，不直接绑定某一家大模型 SDK 或 HTTP API。
 * 这样后续切换模型、记录成本、做固定评测时，不需要改简历解析、面试等业务逻辑。</p>
 */
public interface ModelGateway {
    /**
     * 请求模型返回 JSON 文本。
     *
     * @param request 本次模型调用的业务场景、Prompt 和预算约束
     * @return 调用成功时返回模型结果；未配置或失败时返回空，由业务层执行确定性降级
     */
    Optional<ModelGatewayResult> chatJson(ModelGatewayRequest request);
}
