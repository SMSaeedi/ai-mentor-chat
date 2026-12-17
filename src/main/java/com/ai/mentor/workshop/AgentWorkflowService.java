package com.ai.mentor.workshop;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

@Service
public class AgentWorkflowService implements ApplicationRunner {
    private static final Logger logger = LoggerFactory.getLogger(AgentWorkflowService.class);
    private static final int MAX_REQUEST_LENGTH = 2_000;
    private static final BigDecimal MAXIMUM_PRICE_LIMIT = new BigDecimal("9999999999.99");

    private final JdbcTemplate jdbcTemplate;
    private final AgentWorkshopService agent;
    private final ObjectMapper objectMapper;
    private final Executor executor;

    public AgentWorkflowService(JdbcTemplate jdbcTemplate, AgentWorkshopService agent,
                                ObjectMapper objectMapper,
                                @Qualifier("agentTaskExecutor") Executor executor) {
        this.jdbcTemplate = jdbcTemplate;
        this.agent = agent;
        this.objectMapper = objectMapper;
        this.executor = executor;
    }

    public TaskDetails createShoppingTask(String request, BigDecimal maximumPrice) {
        validateRequest(request);
        if (maximumPrice != null && maximumPrice.signum() <= 0)
            throw new IllegalArgumentException("maximumPrice must be greater than zero.");
        if (maximumPrice != null && maximumPrice.compareTo(MAXIMUM_PRICE_LIMIT) > 0)
            throw new IllegalArgumentException("maximumPrice must not exceed 9999999999.99.");
        return createTask(TaskType.SHOPPING, request, maximumPrice);
    }

    public TaskDetails createJobSearchTask(String request) {
        validateRequest(request);
        return createTask(TaskType.JOB_SEARCH, request, null);
    }

    public Dashboard dashboard() {
        List<TaskSummary> tasks = jdbcTemplate.query("""
                select id, type, request_text, status, progress, progress_message,
                       created_at, updated_at
                from agent_workflow_tasks
                order by created_at desc
                limit 100
                """, (rs, rowNum) -> new TaskSummary(
                rs.getString("id"), TaskType.valueOf(rs.getString("type")),
                rs.getString("request_text"), rs.getString("status"),
                rs.getInt("progress"), rs.getString("progress_message"),
                rs.getTimestamp("created_at").toLocalDateTime(),
                rs.getTimestamp("updated_at").toLocalDateTime()));
        return new Dashboard(tasks, tasks.size());
    }

    public TaskDetails getTask(String id) {
        if (id == null || id.isBlank())
            throw new IllegalArgumentException("task id must not be blank.");
        TaskRow task = jdbcTemplate.query("""
                        select id, type, request_text, maximum_price, status, progress,
                               progress_message, result_json, error_message, created_at, updated_at
                        from agent_workflow_tasks where id = ?
                        """, (rs, rowNum) -> mapTask(rs), id)
                .stream().findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Task not found: " + id));
        List<TaskEvent> events = jdbcTemplate.query("""
                select event_type, message, created_at
                from agent_workflow_events
                where task_id = ?
                order by id asc
                """, (rs, rowNum) -> new TaskEvent(
                rs.getString("event_type"), rs.getString("message"),
                rs.getTimestamp("created_at").toLocalDateTime()), id);
        return task.toDetails(events);
    }

    public TaskDetails retryTask(String id) {
        TaskDetails task = getTask(id);
        if (!"FAILED".equals(task.status()))
            throw new IllegalArgumentException("Only failed tasks can be retried.");
        return createTask(task.type(), task.request(), task.maximumPrice());
    }

    @Override
    public void run(ApplicationArguments args) {
        List<String> interruptedTasks = jdbcTemplate.query("""
                select id from agent_workflow_tasks where status in ('QUEUED', 'RUNNING')
                """, (rs, rowNum) -> rs.getString("id"));
        for (String id : interruptedTasks) {
            String message = "The application restarted before this task finished. Create a new task to retry.";
            updateTask(id, "FAILED", 100, message, null, message);
            addEvent(id, "FAILED", message, LocalDateTime.now());
        }
    }

    private TaskDetails createTask(TaskType type, String request, BigDecimal maximumPrice) {
        String id = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now();
        jdbcTemplate.update("""
                insert into agent_workflow_tasks
                    (id, type, request_text, maximum_price, status, progress,
                     progress_message, created_at, updated_at)
                values (?, ?, ?, ?, 'QUEUED', 0, 'Waiting for a background worker.', ?, ?)
                """, id, type.name(), request.strip(), maximumPrice, now, now);
        addEvent(id, "QUEUED", "Task queued for background research.", now);
        try {
            executor.execute(() -> processTask(id, type, request.strip(), maximumPrice));
        } catch (RejectedExecutionException exception) {
            updateTask(id, "FAILED", 0, "The background queue is full.", null,
                    "The queue is full. Please try again later.");
            addEvent(id, "FAILED", "Task could not be queued because the background queue is full.",
                    LocalDateTime.now());
        }
        return getTask(id);
    }

    private void processTask(String id, TaskType type, String request, BigDecimal maximumPrice) {
        updateTask(id, "RUNNING", 10, "Researching public listings.", null, null);
        addEvent(id, "RUNNING", "Background research started.", LocalDateTime.now());
        try {
            AgentWorkshopService.RunResult result = agent.run(
                    "workflow-" + id, researchPrompt(type, request, maximumPrice), 7, 5, null, null);
            String resultJson = objectMapper.writeValueAsString(new ResearchResult(
                    result.answer(), result.steps(), result.toolCalls()));
            String message = type == TaskType.SHOPPING
                    ? "Research complete. Review the product and complete checkout yourself."
                    : "Research complete. Review each role and submit applications yourself.";
            updateTask(id, "NEEDS_REVIEW", 100, message, resultJson, null);
            addEvent(id, "NEEDS_REVIEW", message, LocalDateTime.now());
        } catch (RuntimeException | JsonProcessingException exception) {
            logger.error("Background agent workflow {} failed", id, exception);
            String message = "Research failed. Check application logs, then create a new task to retry.";
            updateTask(id, "FAILED", 100, message, null, message);
            addEvent(id, "FAILED", message, LocalDateTime.now());
        }
    }

    private String researchPrompt(TaskType type, String request, BigDecimal maximumPrice) {
        if (type == TaskType.SHOPPING) {
            String budget = maximumPrice == null ? "No maximum price was provided."
                    : "Maximum listed price: " + maximumPrice.toPlainString() + " toman.";
            return """
                    Find matching products on Digikala for this request: %s
                    %s Search public web information and return candidate product names, listed prices
                    if verifiable, and direct product URLs. Clearly mark details you could not verify.
                    Do not log in, add anything to a cart, place an order, or claim a purchase was made.
                    """.formatted(request, budget);
        }
        return """
                Find current job listings matching these criteria: %s
                Search public web information and return role title, employer, location, listed details,
                and a direct job listing or employer application URL when verifiable. Clearly mark details
                you could not verify. Do not log in, submit an application, or claim one was made.
                """.formatted(request);
    }

    private void validateRequest(String request) {
        if (request == null || request.isBlank())
            throw new IllegalArgumentException("request must not be blank.");
        if (request.length() > MAX_REQUEST_LENGTH)
            throw new IllegalArgumentException("request must not exceed 2000 characters.");
    }

    private void updateTask(String id, String status, int progress, String progressMessage,
                            String result, String error) {
        jdbcTemplate.update("""
                update agent_workflow_tasks
                set status = ?, progress = ?, progress_message = ?, result_json = ?,
                    error_message = ?, updated_at = ?
                where id = ?
                """, status, progress, progressMessage, result, error, LocalDateTime.now(), id);
    }

    private void addEvent(String taskId, String eventType, String message, LocalDateTime createdAt) {
        jdbcTemplate.update("""
                insert into agent_workflow_events (task_id, event_type, message, created_at)
                values (?, ?, ?, ?)
                """, taskId, eventType, message, createdAt);
    }

    private TaskRow mapTask(ResultSet rs) throws SQLException {
        LocalDateTime createdAt = rs.getTimestamp("created_at").toLocalDateTime();
        BigDecimal price = rs.getBigDecimal("maximum_price");
        return new TaskRow(rs.getString("id"), TaskType.valueOf(rs.getString("type")),
                rs.getString("request_text"), price, rs.getString("status"), rs.getInt("progress"),
                rs.getString("progress_message"), rs.getString("result_json"),
                rs.getString("error_message"), createdAt,
                rs.getTimestamp("updated_at").toLocalDateTime());
    }

    public enum TaskType {
        SHOPPING,
        JOB_SEARCH
    }

    public record Dashboard(List<TaskSummary> tasks, int total) {}

    public record TaskSummary(String id, TaskType type, String request, String status, int progress,
                              String progressMessage, LocalDateTime createdAt, LocalDateTime updatedAt) {}

    public record TaskDetails(String id, TaskType type, String request, BigDecimal maximumPrice,
                              String status, int progress, String progressMessage, String result,
                              String error, LocalDateTime createdAt, LocalDateTime updatedAt,
                              List<TaskEvent> events) {}

    public record TaskEvent(String type, String message, LocalDateTime createdAt) {}

    public record ResearchResult(String answer, int modelSteps,
                                 List<AgentWorkshopService.ToolUse> searchObservations) {}

    private record TaskRow(String id, TaskType type, String request, BigDecimal maximumPrice,
                           String status, int progress, String progressMessage, String result,
                           String error, LocalDateTime createdAt, LocalDateTime updatedAt) {
        private TaskDetails toDetails(List<TaskEvent> events) {
            return new TaskDetails(id, type, request, maximumPrice, status, progress,
                    progressMessage, result, error, createdAt, updatedAt, events);
        }
    }
}
