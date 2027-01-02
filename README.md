# VRipper!

A cross-platform gallery ripper for [vipergirls.to](https://vipergirls.to).

![GitHub Image](/image.png)

## Table of Contents

- [Supported Image Hosts](#supported-image-hosts)
- [Installation](#installation)
  - [Download](#download)
  - [Application Data](#application-data)
  - [Run from JAR](#run-from-jar)
- [Docker](#docker)
  - [Authentication in Docker](#authentication-in-docker)
  - [Run with `docker run`](#run-with-docker-run)
  - [Run with Docker Compose](#run-with-docker-compose)
  - [Ports](#ports)
  - [Environment Variables](#environment-variables)
  - [Security Notes](#security-notes)
- [Authentication Explained](#authentication-explained)
- [Important Note About Proxies](#important-note-about-proxies)
- [Feed API](#feed-api)
  - [Thread Library and Subscriptions](#thread-library-and-subscriptions)
  - [Incremental Refresh](#incremental-refresh)
- [Build from Source](#build-from-source)
- [Scaling to large libraries](docs/scalability.md)
- [Donation](#donation)

## Supported Image Hosts

The following hosts are supported:

* acidimg.cc
* imagetwist.com
* imagezilla.com
* imgspice.com
* imagebam.com
* imgbox.com
* imx.to
* pimpandhost.com
* pixhost.to
* pixxxels.cc
* turboimagehost.com
* postimg.cc
* imagevenue.com
* pixroute.to
* vipr.im

## Installation

### Download

<img src="https://github.com/stashapp/stash/raw/develop/docs/readme_assets/windows_logo.svg" width="100%" height="75"> Windows | <img src="https://github.com/stashapp/stash/raw/develop/docs/readme_assets/mac_logo.svg" width="100%" height="75"> macOS (Intel) | <img src="https://github.com/stashapp/stash/raw/develop/docs/readme_assets/mac_logo.svg" width="100%" height="75"> macOS (Apple silicon) | <img src="https://github.com/stashapp/stash/raw/develop/docs/readme_assets/linux_logo.svg" width="100%" height="75"> Linux  | <img src="https://images.vexels.com/media/users/3/166401/isolated/preview/b82aa7ac3f736dd78570dd3fa3fa9e24-java-programming-language-icon-by-vexels.png" width="100%" height="75"> Java
:---:|:---:|:---:|:---:|:---:
[Installer (EXE)](https://github.com/dev-claw/vripper-project/releases/latest/download/vripper-windows-installer.exe) <br /> [Installer (MSI)](https://github.com/dev-claw/vripper-project/releases/latest/download/vripper-windows-installer.msi) <br /> [Portable (ZIP)](https://github.com/dev-claw/vripper-project/releases/latest/download/vripper-windows-portable.zip) | [Installer (DMG)](https://github.com/dev-claw/vripper-project/releases/latest/download/vripper-macos-x86_64.dmg) <br /> [Installer (PKG)](https://github.com/dev-claw/vripper-project/releases/latest/download/vripper-macos-x86_64.pkg) <br /> [Portable (ZIP)](https://github.com/dev-claw/vripper-project/releases/latest/download/vripper-macos-portable.x86_64.zip) | [Installer (DMG)](https://github.com/dev-claw/vripper-project/releases/latest/download/vripper-macos-arm64.dmg) <br /> [Installer (PKG)](https://github.com/dev-claw/vripper-project/releases/latest/download/vripper-macos-arm64.pkg) <br /> [Portable (ZIP)](https://github.com/dev-claw/vripper-project/releases/latest/download/vripper-macos-portable.arm64.zip)  | [Linux (amd64) (DEB)](https://github.com/dev-claw/vripper-project/releases/latest/download/vripper-linux-amd64.deb) <br /> [Linux (x86_64) (RPM)](https://github.com/dev-claw/vripper-project/releases/latest/download/vripper-linux-x86_64.rpm) <br /> [Portable (ZIP)](https://github.com/dev-claw/vripper-project/releases/latest/download/vripper-linux-portable.zip) | [Java GUI (Linux x86_64)](https://github.com/dev-claw/vripper-project/releases/latest/download/vripper-gui-linux-x86_64.jar) <br /> [Java GUI (Windows x86_64)](https://github.com/dev-claw/vripper-project/releases/latest/download/vripper-gui-windows-x86_64.jar) <br /> [Java GUI (macOS x86_64)](https://github.com/dev-claw/vripper-project/releases/latest/download/vripper-gui-macos-x86_64.jar) <br /> [Java GUI (macOS arm64)](https://github.com/dev-claw/vripper-project/releases/latest/download/vripper-gui-macos-aarch64.jar) <br /> [Java Web (noarch)](https://github.com/dev-claw/vripper-project/releases/latest/download/vripper-noarch-web.jar)

Source code and previous versions are available on
the [Releases page](https://github.com/dev-claw/vripper-project/releases).

### Application Data

Application data (application logs, settings and persisted data) is stored in:

* Windows --> `C:\USERS\<your Windows username>\vripper`
* Linux and macOS --> `HOME_FOLDER/.config/vripper`
* When running from a JAR --> in the location where you launched the JAR (for both GUI and WEB)

### Run from JAR

You need Java 21+, which you can download from https://adoptium.net/.

Download the latest JAR file from the Releases page, open a command prompt and run it using one of the following commands.

For the GUI app:

    javaw -jar vripper-gui.jar

For the WEB app:

    java -jar vripper-web.jar

> When running the WEB app, set `WEB_USERNAME` and `WEB_PASSWORD` before starting it if you do not want to use the
> built-in `admin` / `admin` fallback. See [Authentication Explained](#authentication-explained).

## Docker

The project is supplied as a container image and can be run locally or in production using Docker.

### Authentication in Docker

**The Web UI requires a login.** Before the Web UI or REST/WebSocket endpoints can be used, you must sign in at
`/login` with the credentials configured through:

- `WEB_USERNAME` — Web UI username
- `WEB_PASSWORD` — Web UI password

Both variables should be set when starting the container. If they are omitted, the packaged application falls back to
`admin` / `admin`, which is insecure for any reachable deployment. Set strong, explicit values in `docker run` or your
Docker Compose file.

The Web UI login is separate from the in-app **ViperGirls → Account → Authentication** option. The latter is an
optional ViperGirls forum login used for subscriptions, likes, and authenticated API actions. See
[Authentication Explained](#authentication-explained).

### Run with `docker run`

```bash
docker run -d \
  -p 30000:30000 \
  -p 8080:8080 \
  -e WEB_USERNAME=admin \
  -e WEB_PASSWORD=your-secret-password \
  -e GRPC_ENABLED=true \
  -e GRPC_PASSPHRASE=my-secure-secret \
  ghcr.io/dev-claw/vripper-web:latest
```

### Run with Docker Compose

```yaml
services:
  app:
    image: ghcr.io/dev-claw/vripper-web:latest
    environment:
      - WEB_USERNAME=admin
      - WEB_PASSWORD=your-secret-password
      - GRPC_ENABLED=true
      - GRPC_PASSPHRASE=super-secret-passphrase
    ports:
      - "30000:30000"
      - "8080:8080"
```

### Ports

By default:

- **Web UI:** `8080`
- **gRPC server/client:** `30000`

You can override these with the `SERVER_PORT` and `GRPC_PORT` environment variables.

### Environment Variables

| Variable | Default | Required | Description |
|---|---|---|---|
| `WEB_USERNAME` | `admin` | Recommended (required for Docker deployments) | Username for the Web UI login (`/login`). |
| `WEB_PASSWORD` | `admin` | Recommended (required for Docker deployments) | Password for the Web UI login (`/login`). |
| `GRPC_ENABLED` | `true` | No | Enables the gRPC server when `true` (case-insensitive); any other value disables it. |
| `GRPC_PASSPHRASE` | `123` | Recommended whenever gRPC is reachable | Shared secret used by gRPC clients to authenticate. |
| `GRPC_PORT` | `30000` | No | Port used by the gRPC server. |
| `SERVER_PORT` | `8080` | No | Port used by the Web UI/HTTP server. |
| `VRIPPER_FEED_URL` | ViperGirls feed endpoint | No | Overrides the ViperGirls feed API URL. |

#### `WEB_USERNAME` / `WEB_PASSWORD`

- **Type:** String
- **Default:** `admin` / `admin`
- **Behavior:** Spring Security protects the Web UI, REST API (`/api/**`), and WebSocket endpoints (`/ws/**`).
  Unauthenticated browser requests are redirected to `/login`; unauthenticated API/WebSocket requests receive `401`.
- **Example:**

```bash
export WEB_USERNAME=admin
export WEB_PASSWORD="a-long-random-password"
```

#### `GRPC_ENABLED`

- **Type:** String (interpreted as Boolean)
- **Accepted values:** `true` (case-insensitive) to enable; any other value or unset → disabled
- **Default:** `true`
- **Behavior:** When enabled, the application starts the gRPC server on `GRPC_PORT` (default `30000`). When disabled, the
  gRPC server is not started and remote gRPC connections to this instance are not possible.
- **Example:**

```bash
export GRPC_ENABLED=false
```

#### `GRPC_PASSPHRASE`

- **Type:** String
- **Default:** `123`
- **Purpose:** Shared secret used to authenticate gRPC clients. Always override the default before exposing the gRPC
  port, or disable gRPC with `GRPC_ENABLED=false`.
- **Example:**

```bash
export GRPC_PASSPHRASE="my-very-strong-passphrase"
```

### Security Notes

- Always set `WEB_USERNAME` and `WEB_PASSWORD` explicitly in Docker. Do not leave the default `admin` / `admin`
  credentials in place.
- Do not expose the gRPC port publicly unless required. If you need it, set a strong `GRPC_PASSPHRASE` or disable it
  with `GRPC_ENABLED=false`.
- For production, prefer storing secrets through your orchestrator's secret mechanism rather than writing them directly
  in a Compose file.
- The Web UI login and the ViperGirls account settings are independent; changing one does not change the other.

## Authentication Explained

VRipper has two separate authentication mechanisms:

### 1. Web UI Login (required)

This protects access to the VRipper Web UI and its REST/WebSocket endpoints. It is always enabled and is configured with
environment variables:

- `WEB_USERNAME`
- `WEB_PASSWORD`

The login page is served at `/login`; logout is available at `/logout`. If the environment variables are not set, the
application falls back to `admin` / `admin`. For Docker and any shared deployment, always configure your own values.

### 2. ViperGirls Account Authentication (optional)

The **Authentication** toggle found in the app under **Settings → ViperGirls → Account** (and in the GUI under
ViperGirls settings) is not for logging into VRipper. It controls whether VRipper logs into your **ViperGirls forum
account** using the username and password entered there.

When enabled, it allows VRipper to:

- fetch and watch your ViperGirls **Subscriptions**
- leave likes/thanks on posts when **Leave likes** is enabled, optionally only if at least a set percentage
  of the post's images has downloaded
- perform other actions that require an authenticated ViperGirls session

When disabled or when the credentials are empty, VRipper works anonymously: public links and Thread Library features
still work, but subscriptions and authenticated actions are unavailable. This setting is stored in VRipper's application
settings and is independent of `WEB_USERNAME` / `WEB_PASSWORD`.

## Important Note About Proxies

The use of proxies within VRipper is worthless, please stop using them **for now**. You will get **403 error** codes.

**403** is a response code coming from Cloudflare to block VRipper from accessing the site. Cloudflare is doing the job it
is supposed to do, which is blocking automated requests from accessing the site.

If your ISP is blocking access to the `vipergirls.to` domain, consider using a VPN or
[Cloudflare WARP](https://one.one.one.one/) to bypass the block.

## Feed API

VRipper uses the ViperGirls feed API v2 (`vr.php`) through the `viper.click` domain. The feed endpoint can be
overridden with the `VRIPPER_FEED_URL` environment variable or the `-Dvripper.feed.url` system property.

The v2 API provides thread and post metadata (author, post date, edit date, starter, reply/view counts, latest post
information), gzip compression and ETag caching.

### Thread Library and Subscriptions

**Thread Library** holds multi-post threads added from links. If a link resolves to a single post, or to a thread at or
below the configured auto-queue threshold, it is queued directly for download. Larger threads stay in the Thread
Library so the user can choose which posts to grab.

**Subscriptions** is a separate, authentication-only list of the user's ViperGirls subscriptions. It is never merged
into the Thread Library. Subscribed threads can still be opened to grab individual posts.

### Incremental Refresh

Thread Library refreshes use the persisted `newest_postid` with the API's `since` parameter, so only posts newer than
the last known post are fetched. `since` does not catch posts approved later by a moderator or images added to old
posts; a full refresh now and then catches those, and ETag makes it cheap. `dedupe=1` only deduplicates within one
response, so VRipper keeps its own downloaded-post list across runs.

All thread requests are paged: VRipper always sends `limit=500` and follows `pager.next_after` with `since` until
`pager.more` is `0`. Pages are combined before metadata, auto-queue decisions, and post selection are evaluated, so
large threads no longer depend on a single oversized response. Image deduplication is applied across the collected
pages, not only within one API response.

The watcher refreshes subscription metadata when a ViperGirls account is configured, and refreshes Thread Library
metadata without authentication. It is refresh-only: it does not queue posts automatically. It uses the configured
interval (5-1440 minutes), applies jitter and exponential backoff on failures, prevents overlapping refreshes, and
persists its last run/result in `watcher-state.json` under the VRipper application data directory.

## Build from Source

You need JDK 21 and a recent version of Maven 3.8.x+.

To build, run the following command:

    mvn clean install

The build artifact is located under:

    vripper-project\vripper-gui\target\vripper-gui-{{version}}-jar-with-dependencies.jar

The JAR only contains native libraries for the build host's platform. Use one of the `platform-linux-x86_64`,
`platform-windows-x86_64`, `platform-macos-x86_64` or `platform-macos-aarch64` profiles to build for a specific
platform, for example:

    mvn -Pplatform-macos-aarch64 package -pl vripper-gui -am

Copy the artifact into any other folder and run:

    java -jar vripper-gui-{{version}}-jar-with-dependencies.jar

## Benchmarking

VRipper includes a self-contained synthetic benchmark tool and optional runtime diagnostics
(`VRIPPER_BENCHMARK=1` or `-Dvripper.benchmark=true`) that log database latency and, in the
GUI, JavaFX thread responsiveness. See [docs/benchmark.md](docs/benchmark.md) for usage,
scenarios, and report fields.

## Donation

To support this project, you can make a donation to its current maintainer:

[!["Buy Me A Coffee"](https://www.buymeacoffee.com/assets/img/custom_images/orange_img.png)](https://buymeacoffee.com/devclaw)

Or with cryptocurrency:

ETH: 0xDdac82B16dC5E3D742fc915ffF583D8548A301cA

BTC: bc1qcqudnkrndwyadsjwrxww42svkf8trnzx3c8vlr
