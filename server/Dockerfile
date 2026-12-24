# syntax=docker/dockerfile:1
FROM --platform=$BUILDPLATFORM golang:1.27.5-alpine AS build
WORKDIR /src
COPY go.mod go.sum ./
RUN go mod download
COPY cmd cmd
COPY internal internal
ARG TARGETOS TARGETARCH VERSION=dev
RUN CGO_ENABLED=0 GOOS=$TARGETOS GOARCH=$TARGETARCH go build -trimpath -ldflags "-s -w -X main.version=$VERSION" -o /equusmap ./cmd/equusmap

FROM --platform=$BUILDPLATFORM alpine:3.23 AS fonts
ADD --checksum=sha256:d117316544b43a5dde7ee761b36e17701e9f85574e181d76a74814240fdbaf34 https://github.com/openmaptiles/fonts/releases/download/v2.0/noto-sans.zip /noto.zip
RUN mkdir /fonts && unzip -q /noto.zip 'Noto Sans Regular/*' 'Noto Sans Bold/*' -d /fonts

FROM eclipse-temurin:25-jre
LABEL org.opencontainers.image.source="https://github.com/equusMonoPectoralis/equusmap" \
      org.opencontainers.image.licenses="GPL-3.0-only"
ENV MAP_TOOL_VERSION=0.11.2
# Created first: some builders would give this folder the mode of the files below, which locks it.
RUN mkdir /app
ADD --chmod=644 --checksum=sha256:ef972d7ce4688c182fe05399dbebc877cb23ea38467f91454f61c9d95fb32248 https://github.com/onthegomap/planetiler/releases/download/v0.11.2/planetiler.jar /app/planetiler.jar
ADD --chmod=644 --checksum=sha256:a89707c0045e4807b2a1180e132e68e108d998709f48b6c94b98a6e281f571a5 https://github.com/komoot/photon/releases/download/1.3.0/photon-1.3.0.jar /app/photon.jar
COPY --from=fonts /fonts /app/fonts
COPY --from=build /equusmap /usr/local/bin/equusmap
# Named volumes inherit this ownership, so nothing runs as root.
RUN mkdir -p /data /routing /photon /transit && chown 1000:1000 /data /routing /photon /transit
USER 1000:1000
WORKDIR /tmp
EXPOSE 8080
ENTRYPOINT ["equusmap"]
CMD ["serve"]
