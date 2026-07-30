package com.resumeai.agent.tool;

/**
 * A2 强类型工具契约。
 *
 * <p>当前固定工作流直接注入并调用三个工具；工具注册表和模型动态选工具属于 A3。</p>
 */
public interface AgentTool<I, O> {
    AgentToolContract contract();

    Class<I> inputType();

    Class<O> outputType();

    O execute(AgentToolContext context, I input);
}
