# Development

How to develop and test Hack & Seek locally and where to look when something
is wrong. The structure is described in [architecture.md](architecture.md).

## Requirements

| Tool | Version | For |
|---|---|---|
| Docker with Compose | current | whole stack, database, challenges |
| Java | JDK 21 | backend (the Gradle wrapper is included) |
| Node.js | 20.19+ or 22.12+ | frontend |
| Python | 3 with `flask` and `pytest` | VPN manager tests |

A Linux host is recommended: the WireGuard container needs the kernel module
and `NET_ADMIN`.

## Environment variables

### Whole stack (`.env` in the repository root)

Template: `env-example`. Every value in square brackets must be replaced.

| Variable | Required | Meaning |
|---|---|---|
| `PASSWORD` | yes | password of the PostgreSQL database |
| `VPN_MANAGER_TOKEN` | yes | shared secret of backend and VPN manager, e.g. `openssl rand -hex 32`. Without it Compose does not start, and the manager refuses to start with the placeholder. |
| `VPN_SERVER_ENDPOINT` | yes | `host:port` the players' WireGuard clients connect to; written into every config. The port must equal `WIREGUARD_PORT`. |
| `FRONTEND_PORT` | no, `80` | port of the web UI |
| `WIREGUARD_PORT` | no, `51820` | UDP port of WireGuard |
| `ADMINER_PORT` | no, `8081` | Adminer, on `127.0.0.1` only |

The server's WireGuard public key is **not** configured; the backend reads it
from the running interface.

### Backend on the host (`has-backend/.env`)

Template: `has-backend/env-example`, with the same three required values. The
backend reads the file through `spring-dotenv` (`${env.PASSWORD}` in
`application.properties`). Under Docker Compose the environment variables from
`docker-compose.yml` override these values.

## Running locally

### Everything in Docker

```bash
docker compose up -d --build
```

This matches production and is the only setup in which games with VPN work
completely. After code changes rebuild the affected service, e.g.
`docker compose up -d --build backend`.

### Backend on the host

```bash
docker compose up database -d         # PostgreSQL on 127.0.0.1:5432
cd has-backend
cp env-example .env                   # fill in the values
./gradlew bootRun                     # http://localhost:8080
```

The backend talks to Docker through `/var/run/docker.sock`, so the user needs
access to it (group `docker`).

Limitation: the VPN manager is only reachable inside the Compose network as
`wireguard-server:9999`, not from the host. That is enough for work on the
API, game logic and frontend; games with VPN grants are tested in the full
stack.

### Frontend with hot reload

```bash
cd has-frontend
npm install
npm run dev                           # http://localhost:5173
```

Vite forwards `/api` to `http://localhost:8080`, i.e. to a backend running
with `bootRun` on the host. The backend in the Compose stack is deliberately
not published.

## Tests

| Part | Command | Scope | Needs |
|---|---|---|---|
| Backend | `cd has-backend && ./gradlew test` | 159 tests (JUnit 5, Spring Boot Test) | nothing: H2 in memory, Docker mocked |
| VPN manager | `pytest has-vpn` | 39 tests | `flask`, `pytest`; `run_cmd` is stubbed, no iptables runs |
| Frontend | `cd has-frontend && npm run dev`, then `npm run cy:run` | 77 Cypress e2e tests: `auth`, `home`, `dashboard`, `game-detail` | a running Vite server; the API is stubbed with `cy.intercept`, no backend needed |

### CI

The same three suites run in GitHub Actions on every push to `main` and every
pull request (`.github/workflows/ci.yml`), together with a build of all
Compose and challenge images. A failing run uploads the backend test report
or the Cypress screenshots as an artifact.

### Single tests

```bash
./gradlew test --tests '*VpnServiceTest'
./gradlew test --tests '*GameServiceTest.startGame*'
```

Note: a filter starting with the package (`Diplo10.service...`) finds
nothing. Gradle reads a pattern starting with a capital letter as a plain
class name, so start it with `*`.

Cypress interactive: `npm run cy:open`.

### Test configuration

`has-backend/src/test/resources/application.properties` replaces the normal
configuration during tests: H2 instead of PostgreSQL, `ddl-auto=create-drop`.
Docker and the VPN manager are mocked in the tests.

## Inspecting and troubleshooting

| What | How |
|---|---|
| Logs | `docker compose logs -f backend` (or `wireguard-server`, `frontend`) |
| Database | Adminer at `http://127.0.0.1:8081` (system PostgreSQL, server `database`, user `postgres`, database `has`) or `docker compose exec database psql -U postgres -d has` |
| WireGuard peers | `docker exec has-wireguard-server wg show wg0` |
| Firewall | `docker exec has-wireguard-server iptables -S FORWARD` |
| Game networks | `docker network ls --filter name=net_game` |
| Challenge containers | `docker ps --filter label=type=challenge` |
| VPN manager | `docker exec has-wireguard-server wget -qO- 127.0.0.1:9999/health` |

Adminer and PostgreSQL listen on `127.0.0.1` only. From another machine they
are reachable through an SSH tunnel, e.g. `ssh -L 8081:127.0.0.1:8081 <server>`.

### Common problems

| Symptom | Cause |
|---|---|
| `docker compose up` aborts with "set VPN_MANAGER_TOKEN in .env" | required value missing in `.env` |
| VPN config download or game start returns `503` ("VPN server is not running") | WireGuard container is not running or still starting; `docker compose up -d` starts it. All services restart on their own after a reboot (`restart: unless-stopped`). |
| Database container does not start | `PASSWORD` too simple |
| Players reach nothing after a WireGuard restart | wait about 20–30 s until `VpnResyncService` has restored everything |
| All players are logged out | the backend was restarted; sessions live in memory only |
| All players must download their config again | `config/server/` was deleted, the server has new keys |
| Ping and HTTP to the challenges work, SSH hangs at `expecting SSH2_MSG_KEX_ECDH_REPLY` | tunnel packets too large for the player's connection; configs downloaded before the `MTU = 1280` line was added need to be downloaded again |

## Conventions

- **Backend:** controller → service → repository; controllers return DTOs
  from `Diplo10.dto`, never entities. Lombok on entities. Javadoc explains
  *why* something is solved the way it is. Logging through
  `System.out`/`System.err` for now.
- **Errors:** `NotFoundException` (404), `IllegalArgumentException` or
  `IllegalStateException` (400), `VpnUnavailableException` (503); the mapping
  is done by `GlobalExceptionHandler`.
- **Security:** endpoints always act as the logged-in user, never through a
  username parameter.
- **Commits:** imperative subject, body explaining the problem and the fix.
