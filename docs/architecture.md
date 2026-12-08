# Architecture

Overview of the Hack & Seek services, how they work together and how backend
and frontend are structured. The course of a game is described in
[game-lifecycle.md](game-lifecycle.md), the VPN in
[vpn-and-isolation.md](vpn-and-isolation.md).

## Services

All services are started through `docker-compose.yml`.

| Service | Image / build | Purpose | Reachable from outside |
|---|---|---|---|
| `frontend` | `has-frontend/` (Vite build, nginx) | serves the Vue app, forwards `/api/` to the backend | yes, `FRONTEND_PORT` (default 80) |
| `backend` | `has-backend/` (Spring Boot) | REST API, game logic, controls Docker through `/var/run/docker.sock` | no |
| `database` | `postgres:15-alpine` | database `has`, data in the volume `has-db-data` | only `127.0.0.1:5432` |
| `adminer` | `adminer` | database UI for admins | only `127.0.0.1:ADMINER_PORT` (default 8081) |
| `wireguard-server` | `has-vpn/` (linuxserver/wireguard + VPN manager) | WireGuard server for the players, VPN manager on port 9999 | only `WIREGUARD_PORT`/udp (default 51820); port 9999 is not |

At runtime the backend adds a Docker network `net_game<id>` per game and one
challenge container per team. It creates these itself, not Compose.

```mermaid
flowchart TB
    subgraph host["Host"]
        subgraph compose["Compose network has_default"]
            frontend["frontend<br/>nginx :80"]
            backend["backend<br/>Spring Boot :8080"]
            db[("database<br/>PostgreSQL")]
            adminer["adminer"]
            wg["wireguard-server<br/>wg0 + VPN manager :9999"]
        end
        subgraph game1["net_game1 · 10.200.1.0/24"]
            c1["Container team A"]
            c2["Container team B"]
        end
        sock["/var/run/docker.sock"]
    end
    browser["Browser"] -->|FRONTEND_PORT| frontend
    player["WireGuard client<br/>10.8.19.x"] -->|WIREGUARD_PORT/udp| wg
    frontend -->|/api/| backend
    backend --> db
    adminer --> db
    backend -->|token| wg
    backend --> sock
    sock -.creates.-> game1
    wg ---|attached| game1
```

### Who talks to whom

- **Browser → frontend:** the browser loads the Vue app and sends every API
  call to the same host. nginx forwards `/api/` to `backend:8080`, so the
  backend is never reachable directly and there are no CORS issues.
- **Backend → database:** JPA/Hibernate over
  `jdbc:postgresql://database:5432/has`. Hibernate creates the schema itself
  (`ddl-auto=update`).
- **Backend → Docker:** through the mounted Docker socket (docker-java). The
  backend creates game networks and challenge containers, reads image labels
  and runs commands inside containers, for example `wg` in the WireGuard
  container or `healthcheck.sh` in the challenges.
- **Backend → VPN manager:** HTTP to `wireguard-server:9999`, protected by the
  shared `VPN_MANAGER_TOKEN`. The manager sets the iptables rules that decide
  which player reaches which game network.
- **Player → challenges:** through the WireGuard tunnel. The WireGuard
  container is attached to every running game network and only forwards what
  the firewall rules allow.

## Backend

Spring Boot 3.5.6, Java 21, Gradle. Package `Diplo10`:

| Package | Content |
|---|---|
| `controller` | REST controllers (`/api/...`), take requests and return DTOs |
| `dto` | response objects (`GameView`, `TeamView`, `PlayerSummary`, `ChallengeDTO`, `DefeatLogEntry`) |
| `service` | game logic: `GameService`, `FlagService`, `PlayerService`, `FriendService`, `FriendrequestService`, `ScoreboardService` |
| `service.orchestration` | Docker: `OrchestrationService`, `ContainerService`, `NetworkService`, `ImageService`, `MonitoringService` |
| `service.vpn` | `VpnService` (keys, peers, configs), `VpnManagerClient` (HTTP to the manager), `VpnResyncService` |
| `entity` | JPA entities |
| `repository` | Spring Data repositories |
| `exception` | custom exceptions and `GlobalExceptionHandler` |
| `config` | security, Docker client, web configuration |

The layers are classic: controller → service → repository. Controllers never
return entities, always DTOs, so no internal fields leak. Fields holding
secrets (password hash, VPN keys, flag, root password) are additionally marked
`@JsonIgnore`.

### Scheduled jobs

| Service | Interval | Job |
|---|---|---|
| `MonitoringService` | every 30 s | checks every challenge container of running games (see [game-lifecycle.md](game-lifecycle.md#monitoring)) |
| `VpnResyncService` | every 15 s | notices a restart of the WireGuard container and restores the VPN (see [vpn-and-isolation.md](vpn-and-isolation.md#recovery-after-a-restart)) |

### Security

- **Login:** form POST to `/api/auth/login` (Spring Security `formLogin`),
  logout via `/api/auth/logout`. Passwords are hashed with BCrypt.
- **Session:** cookie, `HttpOnly`, `SameSite=Lax`, valid for 7 days. Sessions
  are kept in the backend's memory; after a backend restart everyone has to
  log in again.
- **Access:** everything except `/api/auth/**` requires a session. Without one
  the backend answers `401` instead of redirecting, since it is a pure JSON
  API.
- **CSRF** is disabled.
- **Caller checks:** endpoints always act as the logged-in user; there are no
  parameters to act on someone else's behalf. Who may do what in a game is
  listed in [game-lifecycle.md](game-lifecycle.md#permissions).

### Error handling

`GlobalExceptionHandler` maps exceptions to HTTP status codes:

| Exception | Status |
|---|---|
| `NotFoundException` | 404 |
| `IllegalArgumentException`, `IllegalStateException` | 400 |
| `VpnUnavailableException` (WireGuard unreachable) | 503 |

### API overview

| Area | Endpoints |
|---|---|
| `/api/auth` | `POST /register`, `POST /login`, `POST /logout`, `GET /me` |
| `/api/user` | `GET /?username=` (a player's points), `GET /me`, `GET /me/vpn-config` |
| `/api/games` | `GET /challenges`, `POST /create`, `GET /`, `GET /{id}`, `POST /{id}/start`, `POST /{id}/stop`, `POST /{id}/submit-flag`, `GET /{id}/defeat-log`, `POST /{id}/dismiss`, `GET /{id}/credentials` |
| `/api/friend` | `POST /` (send request), `GET /requests`, `POST /acceptRequest`, `POST /refuseRequest`, `GET /friends`, `DELETE /?friend=` (remove friend) |
| `/api/scoreboard` | `GET /` (your friends and yourself) |

## Data model

```mermaid
erDiagram
    PLAYER ||--o{ GAME : "creates"
    PLAYER }o--o{ PLAYER : "friends"
    PLAYER }o--o{ TEAM : "member"
    GAME }o--o{ TEAM : "team_list"
    GAME |o--o| TEAM : "winner"
    TEAM ||--o| CONTAINER_ENTITY : "has"
    GAME ||--o{ CONTAINER_ENTITY : "contains"

    PLAYER {
        string player PK "username"
        string password "BCrypt hash"
        int points
        string vpnIp "10.8.19.x"
        string vpnPrivateKey
        string vpnPublicKey
    }
    GAME {
        long id PK
        string name
        string description
        int points
        date created_at
        datetime started_at
        datetime finished_at
    }
    TEAM {
        string name PK "name_game<id>"
        int gameId
        string challenge "image name"
        int score
        bool defeated
        bool disqualified
    }
    CONTAINER_ENTITY {
        long id PK
        string containerId "Docker ID"
        string networkId
        string image
        string ipAddress
        string flag
        string rootPassword
        string flagPath
        int points
        bool disqualified
    }
```

Three more tables have no foreign keys and are linked only by game ID and team
name:

| Table | Content |
|---|---|
| `friendrequest` | open friend requests (`requester`, `receiver`) |
| `flag_submission` | every successful flag submission: attacking and defeated team, points, time; the defeat log is built from it |
| `sla_event` | result of every monitoring check: team, container, kind of check, passed or not |

A team always belongs to exactly one game; its name therefore contains the
game ID (`<name>_game<id>`), so equally named teams of different games do not
collide.

## Frontend

Vue 3 with Vite, Pinia, Vue Router, Tailwind CSS 4 and axios.

| Folder | Content |
|---|---|
| `views/` | pages: `HomeView`, `LoginView`, `RegisterView`, `DashboardView`, `GameDetailView` |
| `components/` | `Game`, `CreateGameModal`, `Scoreboard`, `Friends`, `AddFriends`, `FriendRequests`, `VpnManagement`, navigation bars |
| `services/` | one module per API area (`GameService`, `UserService`, `FriendService`, `ScoreboardService`, `VpnService`) |
| `stores/auth.js` | Pinia store for the login state |
| `router/` | routes and guards |

| Route | Page | Access |
|---|---|---|
| `/` | start page | logged-in users are redirected to the dashboard |
| `/login`, `/register` | login, registration | public |
| `/dashboard` | games, friends, scoreboard, VPN | logged in only |
| `/game/:id` | game view with teams, credentials, flag submission, defeat log | logged in only |

Before protected pages the router guard asks the backend through the auth
store whether the session is still valid and otherwise redirects to `/login`.
axios sends the session cookie with every call (`withCredentials`).

The Cypress tests in `has-frontend/cypress/` stub the API with `cy.intercept`,
so they run without a backend (see [development.md](development.md)).
