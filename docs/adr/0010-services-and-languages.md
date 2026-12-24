# 10. Optional services and languages

Date: 2026-12-24. Status: accepted.

## Decision

- **One setting per service**, on by default. The server can then tell a breakdown (on, but silent) from a choice (off), and the app gives the right message.
- **A container turned off stays and sleeps**, instead of Compose profiles. One line in `.env` is enough, and `docker compose up -d` stays the only command.
- **`/api/v1/health` always answers** and gives a state per service. The app reads it every 30 seconds. The API checks the engines at each request, with a limit of 2 seconds, and never waits for them to start.
- **Data that is being prepared is not a breakdown**, so it has its own state.
- **Languages are Android resources.** Android 13 and later apply the choice; before, the app does. Kabyle falls back to French, for long texts, for the voice and for the server, because neither the voices nor the routing engine know it.
- **Home Assistant through its REST sensors**, not an integration to maintain: the two useful things, an alert and a departure time, need no code.

## Consequences

- A sleeping container still appears in `docker compose ps`, as healthy.
- Every new text needs a French translation: the build fails without it.
