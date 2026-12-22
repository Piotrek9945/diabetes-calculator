# 7. Deployment View

| Node                         | Content                                          |
|------------------------------|--------------------------------------------------|
| nginx 1.27 (home server)     | Reverse proxy in front of Tomcat (see below)     |
| Tomcat 10.1 (home server)    | `diabetes-calculator.war`, Spring profile `prod` |
| PostgreSQL on localhost:5432 | DB `diabetes-calculator`                         |
| Nightscout on the LAN        | REST API v3 (read and write), JWT auth           |
| Home Assistant               | Public webhook endpoint                          |
| AndroidAPS 4.0.0             | both on Android phone and WearOS device          |
| Gmail SMTP                   | Weekly report e-mail                             |

## Credentials

Machine environment variables of the server, read by Tomcat; none of them is in the repository:

- `NIGHTSCOUT_ACCESS_TOKEN` (`nightscout.access-token`), the Nightscout subject token,
- `HA_NOTIFY_WEBHOOK_ID` (`home-assistant.notify-webhook-id`), the id of the notification webhook,
- `HA_TOKEN`, `ANTHROPIC_API_KEY`, `GEMINI_API_KEY`.

Manual live tests on a development PC need `NIGHTSCOUT_ACCESS_TOKEN` next to `NS_LIVE_URL`.

## Weekly report configuration

Environment variables of the Tomcat process:

- `REPORT_MAIL_USERNAME` (Gmail address) and `REPORT_MAIL_PASSWORD` (Google app password; needs 2-step verification),
- `REPORT_MAIL_TO`, optional `REPORT_MAIL_FROM`,
- `REPORT_ENABLED` (default `true`), `REPORT_MONTHLY_ENABLED` (monthly health report, default `true`), `REPORT_MONTHLY_EFFORT` (its agent, default `high`), `REPORT_MODEL`, `REPORT_EFFORT`,
- `REPORT_PATIENT_BIRTH_YEAR`, `REPORT_PATIENT_DIAGNOSIS_YEAR`, `REPORT_PATIENT_SMOKER` (`true`/`false`),
  `REPORT_PATIENT_CONDITIONS` (comma-separated, in Polish). They default to the owner's facts in
  `application.yml` (born 1992, diabetes since 2017, non-smoker, hypertension and fatty liver), so they are needed
  only to override them. The height for BMI in the monthly report is **hard-coded** to the owner's 175 cm
  (`report.patient.height-cm` in `application.yml`, no environment variable); change it there and redeploy,
- the existing `ANTHROPIC_API_KEY`.

`report.aaps` in `application.yml` (no environment variable) holds the AndroidAPS preferences Nightscout does not
store, keyed by AAPS 4.0.0 preference names (catalog in `AapsSettings`); the owner keeps them in sync with the app. `report.aaps-version` (default `4.0.0`) is the AndroidAPS version the agent reads the source of. The weekly report compares it with the latest stable release from GitHub (`report.aaps-release-url`, empty = off) and flags a newer one (see `docs/raporty.md`); bump it by hand after updating AAPS.
`report.patient.sex` is also only in `application.yml`. Medicines are not configured: the reports read them from the
"Suplementy i leki" tile (§8.14), and the AndroidAPS automations from the "Automatyzacje" tile (§8.14a).

The tables `weekly_report`, `monthly_health_report`, `health_record` and `wearable_daily` are created by
`ddl-auto: update`.

## Reverse proxy (nginx)

External requests (the phone app and the web UI, through Cloudflare) reach the backend through nginx on the home
server: `location /diabetes-calculator` → `http://localhost:8080/diabetes-calculator`. Its config,
`nginx-1.27.2/conf/nginx.conf` on the server, is not in this repository.

- **Request size:** that location sets `client_max_body_size 16m`, the same as the backend's
  `spring.servlet.multipart.max-request-size`. Without it nginx allows only 1 MB and answers a larger photo upload
  with HTTP 413 before Tomcat sees it (the phone shows "Serwer zwrócił HTTP 413"). One meal photo is about
  0.3–0.6 MB, but with the optional side photo the request goes over 1 MB.
- **Diagnosis:** a request that nginx rejects is in nginx's `logs/access.log` but not in Tomcat's
  `localhost_access_log`.
- **After editing** the config, run `nginx -t` and then `nginx -s reload` on the server.

**Logs.** The app writes `logs/diabetes-calculator.log` in Tomcat's folder (`C:\Users\User\server\apache-tomcat-10.1.28`,
`logging.file.name`), rolled daily (`diabetes-calculator.yyyy-MM-dd.N.log`, 30 days, at most 1 GB). Tomcat's
`console.log` holds the same lines but is overwritten on every Tomcat start. `localhost_access_log.*.txt` lists the
requests.
