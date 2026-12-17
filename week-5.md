# Week 5: Retry Failed Background Research

## Selected problem

The repository had no open GitHub issues to pick from, so this week addresses a failure-recovery gap in the Week 4 shopping and job-search workflows: after a task fails, users had to re-enter the same request and could lose its original shopping budget.

## Solution

Failed tasks can now be retried from their details in the workflow dashboard. The retry creates a new task, preserving the original task and its history, request text, workflow type, and (for shopping) maximum price. The failed task remains available for diagnosis.

The API is:

```http
POST /api/agent-workflows/tasks/{id}/retry
```

Only tasks in `FAILED` status can be retried. Other statuses are rejected rather than silently starting duplicate research. The normal task-creation path handles queue limits and background execution, so retries report queue or research failures using the existing task lifecycle.

## Verification

`AgentWorkflowServiceTest` covers retrying a failed shopping task and preserving its request and budget, keeping the original failure record, and rejecting retries for a task that has not failed. Run the tests with:

```powershell
.\mvnw.cmd test
```
