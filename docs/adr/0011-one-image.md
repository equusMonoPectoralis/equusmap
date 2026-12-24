# 11. One image, and a plain compose file

Date: 2026-12-24. Status: accepted.

The official images of Valhalla and MOTIS cannot wait for data, nor start again when it changes. The compose file did this with shell scripts, which were hard to read and could not be tested alone.

- **One image** built on the official one of Valhalla, with the MOTIS and Java programs copied from theirs. Nothing in them is changed.
- **`SERVICE` names the work of each container.** The server starts the engine, watches its data and checks its health: Go code with unit tests.
- **`env_file: .env`** replaces the list of variables. The default values are in the program.
- **No shared block, no script, no optional proxy** in the compose file. Caddy is an example in the guide.

Consequences: the image is about 1 GB, less than the three images before it. A new version of an engine needs a new version of equusMap.
