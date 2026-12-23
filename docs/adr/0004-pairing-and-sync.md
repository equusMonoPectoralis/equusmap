# 4. Pairing and favorites sync

Date: 2026-12-23. Status: accepted.

- A pairing code holds 80 random bits, works once and expires after 10 minutes. It is exchanged for a 256-bit device token. Ten failures per minute block pairing for the whole server.
- The code appears only in the terminal that runs `equusmap pair`, not in container logs.
- Each favorite has a revision. A change based on an old revision is refused and the server copy is returned as a conflict; the app then lets both survive. Clocks are never compared.
