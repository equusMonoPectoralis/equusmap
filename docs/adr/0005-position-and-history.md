# 5. Position and trip history

Date: 2026-12-23. Status: accepted.

- Only the phone's GPS is used. Android's network location is run by Google on most phones and may send nearby Wi-Fi networks. The first position therefore takes longer indoors.
- A remembered trip holds its destination, start, end and distance. The path is not stored: nobody asked for it, and it reveals the most.
- Copying trips to the server needs both `HISTORY_ENABLED=true` and a second switch in the app.
- Erasing the server runs first and keeps the phone connected if it fails, so the user can try again.
