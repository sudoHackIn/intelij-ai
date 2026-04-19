# Restart Services Runbook

Use this runbook when a stand service must be restarted and verified.

## Typical workflow

- connect with `ssh`
- check current status
- run `systemctl --user restart <service>`
- re-check status
- inspect logs after restart
- verify the application endpoint or health signal if available

## Safety notes

- do not restart unrelated services
- always confirm the target service name
- always inspect logs after restart
