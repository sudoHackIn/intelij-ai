# Stand Logs and Debug Runbook

Use this runbook when you need to inspect application state on a stand.

## Typical workflow

- connect to the target host with `ssh`
- inspect service status with `systemctl --user status`
- inspect recent logs with the project-approved log command
- use `less` for large log output when needed
- record the failing symptom before proposing a fix

## Output expectations

Capture:

- current service status
- most recent error lines
- exact failure point if visible
