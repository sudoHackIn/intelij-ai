# Ops Stand Debug

Use this skill when the task requires stand access, service status checks, or
log inspection over SSH.

## Read first

- `docs/ops/runbooks/logs-and-debug.md`
- `docs/ops/runbooks/restart-services.md`

## Workflow

1. Connect to the stand with `ssh`.
2. Inspect service status with `systemctl --user status`.
3. Inspect recent logs.
4. Restart only if the task requires it or the runbook says so.
5. Re-check status and logs after restart.
6. Summarize symptom, suspected cause, and next action.

## Expected result

- clear service state
- relevant log evidence
- explicit verification after any restart
