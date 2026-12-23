# Contribute

Thank you. Open an issue before a large change: [BACKLOG.md](BACKLOG.md) says what is planned.

1. Create a `feature/...` branch from `main`.
2. Keep it to one subject, with tests.
3. Use [Conventional Commits](https://www.conventionalcommits.org), for example `fix(android): keep the route visible`.

Checks run by CI:

```sh
cd server && gofmt -l . && go vet ./... && go test ./...
docker build -t equusmap-server:ci server && server/testdata/smoke.sh equusmap-server ci
cd android && ./gradlew lintDebug testDebugUnitTest assembleDebug
```

Rules that do not bend: no request to a third party while the app is used, no Google Play Services, no position stored or sent without an explicit choice, no search, position or token in the logs, visible texts in `strings.xml`.

Contributions are licensed under GPL-3.0. Be kind: [CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md).
