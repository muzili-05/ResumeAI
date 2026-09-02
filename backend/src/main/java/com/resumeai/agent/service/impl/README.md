# Legacy impl 包说明

这里不再放 Agent 实现类。实现类已和对应职责放在同一个功能包中，例如：

- `AgentRunServiceImpl` -> `agent.service.run`
- `ControlledAgentPlanningService` -> `agent.service.planning`
- `AgentWorkflowProcessor` -> `agent.service.workflow`
- `HumanConfirmationService` -> `agent.service.confirmation`

这是包重构后的兼容说明，不是功能代码缺失。
