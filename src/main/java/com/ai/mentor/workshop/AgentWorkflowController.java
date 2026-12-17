package com.ai.mentor.workshop;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;

@RestController
@RequestMapping("/api/agent-workflows")
public class AgentWorkflowController {
    private final AgentWorkflowService workflows;

    public AgentWorkflowController(AgentWorkflowService workflows) {
        this.workflows = workflows;
    }

    @GetMapping("/dashboard")
    public AgentWorkflowService.Dashboard dashboard() {
        return workflows.dashboard();
    }

    @GetMapping("/tasks/{id}")
    public AgentWorkflowService.TaskDetails task(@PathVariable String id) {
        return workflows.getTask(id);
    }

    @PostMapping("/tasks/{id}/retry")
    public AgentWorkflowService.TaskDetails retryTask(@PathVariable String id) {
        return workflows.retryTask(id);
    }

    @PostMapping("/shopping")
    public AgentWorkflowService.TaskDetails createShoppingTask(
            @RequestBody ShoppingTaskRequest request) {
        return workflows.createShoppingTask(request.request(), request.maximumPrice());
    }

    @PostMapping("/jobs")
    public AgentWorkflowService.TaskDetails createJobSearchTask(
            @RequestBody JobSearchTaskRequest request) {
        return workflows.createJobSearchTask(request.request());
    }

    public record ShoppingTaskRequest(String request, BigDecimal maximumPrice) {}
    public record JobSearchTaskRequest(String request) {}
}
