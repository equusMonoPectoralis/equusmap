# Security

Report a vulnerability privately: GitHub, Security tab, "Report a vulnerability". Do not open a public issue. Remove real addresses, positions and tokens from your report.

Only the latest version gets fixes.

What the server protects: every route except `health` and `pair` needs a device token, only token hashes are stored, containers do not run as root and only one port is open. What it does not do: encryption by itself. Use HTTPS or a VPN.
