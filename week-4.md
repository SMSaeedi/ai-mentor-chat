# Week 4: Background Shopping and Job-Search Agents

This week adds two persistent background research workflows and a small dashboard for tracking their progress. The shopping workflow looks for products matching a request on Digikala; the job workflow looks for positions matching supplied criteria. Both reuse the existing tool-using agent and its public web-search tool.

## Important scope and safety limits

These are research-and-review workflows, not autonomous transaction agents. The project does not have Digikala checkout or job-board application integrations, account credentials, or browser automation. The agents do not log in, add products to a cart, place orders, or submit job applications. Each task stops at `NEEDS_REVIEW`, with its findings available for a person to verify and act on.

Search quality depends on the existing DuckDuckGo Instant Answer search tool and the model's ability to use it. It may not return complete or current product/job listings. Confirm prices, availability, job details, and links directly with the relevant site. Do not put passwords, payment details, or sensitive personal information in task requests.

## Dashboard

Start the application and open:

```text
http://localhost:8080/workflow-dashboard.html
```

The Persian-language page can create shopping and job-search tasks, show the latest 100 tasks, and display a selected task's progress, result, and event history. It refreshes automatically every three seconds. Shopping requests can optionally specify a maximum price in toman.

## Creating tasks

### Digikala product research

`POST /api/agent-workflows/shopping`

```http
Content-Type: application/json

{
  "request": "Wireless noise-cancelling headphones with USB-C charging",
  "maximumPrice": 10000000
}
```

`request` is required and limited to 2,000 characters. `maximumPrice` is optional, expressed in toman, and must be greater than zero and no more than `9999999999.99`.

The worker asks the agent to find candidate product names, verifiable listed prices, and direct product URLs, while clearly marking information it could not verify.

### Job search

`POST /api/agent-workflows/jobs`

```http
Content-Type: application/json

{
  "request": "Junior Java backend roles in Tehran or remote; Spring Boot experience"
}
```

`request` is required and limited to 2,000 characters. The worker asks the agent to find role titles, employers, locations, listing details, and verifiable job or employer application URLs.

Both creation endpoints return the task details, including the generated task ID. A task may initially be `QUEUED` or may already have advanced by the time the response is returned.

## Monitoring tasks

`GET /api/agent-workflows/dashboard` returns summaries for up to the latest 100 tasks. `total` is the number of tasks in that response:

```json
{
  "tasks": [
    {
      "id": "8cf9e432-9481-4bf3-a7cd-1ae245930b0a",
      "type": "SHOPPING",
      "request": "Wireless noise-cancelling headphones",
      "status": "RUNNING",
      "progress": 10,
      "progressMessage": "Researching public listings.",
      "createdAt": "2026-12-08T17:00:00",
      "updatedAt": "2026-12-08T17:00:01"
    }
  ],
  "total": 1
}
```

`GET /api/agent-workflows/tasks/{id}` returns the full task, including `maximumPrice`, serialized research output in `result`, an optional `error`, and the ordered `events` timeline. `result` is a JSON string containing:

```json
{
  "answer": "Research findings and recommendations...",
  "modelSteps": 3,
  "searchObservations": [
    {
      "name": "web_search",
      "observation": "Search results returned by the tool..."
    }
  ]
}
```

Task history is stored in the file-backed H2 database. The `agent_workflow_tasks` table contains task input, type, status, progress, timestamps, and result/error data. `agent_workflow_events` stores each status change and progress message. If the application restarts while a task is `QUEUED` or `RUNNING`, the task is marked `FAILED` with an explanation; create a new task to retry it.

## Background execution and task lifecycle

Tasks are handed to a bounded executor with 2 core threads, up to 4 threads, and a queue capacity of 50. The worker runs the existing agent at checkpoint 7, with up to 5 model steps. It can use the configured public web-search tool, but it has no tools for purchasing or submitting applications.

| Status | Meaning |
|---|---|
| `QUEUED` | Stored and waiting for a worker. |
| `RUNNING` | Public-listing research is underway. |
| `NEEDS_REVIEW` | Research finished; a person must verify the result and take any next action. |
| `FAILED` | Research failed, the queue was full, or the application restarted before completion. |

Errors are recorded on the task rather than being reported as successful results. The dashboard displays progress and event history; it does not provide an approval or purchase/application submission action.

## Running and testing

Run the application with Ollama configured as described in `README.md`:

```powershell
.\mvnw.cmd spring-boot:run
```

The app must be able to reach its configured model and the public web-search endpoint for research to work. Run the tests with:

```powershell
.\mvnw.cmd test
```

Tests cover task validation, research prompts' no-purchase/no-application limits, persistence of workflow progress and results, and dashboard route availability.
