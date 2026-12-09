# 👾 Hack & Seek

**Attack-defense CTF platform**

[![CI](https://github.com/chris-pa21/hack-and-seek/actions/workflows/ci.yml/badge.svg)](https://github.com/chris-pa21/hack-and-seek/actions/workflows/ci.yml)
![Java 21](https://img.shields.io/badge/Java-21-007396?logo=openjdk&logoColor=white)
![Spring Boot 3.5](https://img.shields.io/badge/Spring%20Boot-3.5-6DB33F?logo=springboot&logoColor=white)
![Vue 3](https://img.shields.io/badge/Vue-3-4FC08D?logo=vuedotjs&logoColor=white)
![PostgreSQL 15](https://img.shields.io/badge/PostgreSQL-15-4169E1?logo=postgresql&logoColor=white)
![Docker](https://img.shields.io/badge/Docker-Compose-2496ED?logo=docker&logoColor=white)
![WireGuard](https://img.shields.io/badge/WireGuard-VPN-88171A?logo=wireguard&logoColor=white)
![License: MIT](https://img.shields.io/badge/License-MIT-yellow)

## What is it?

In Hack & Seek every team gets its own deliberately vulnerable container; the
challenge running in it is chosen per team. The goal is to find the weaknesses
in the opponents' containers and capture their flags while securing your own.
Patching is encouraged; simply closing ports or breaking the service is
penalised. Every game runs in its own network, isolated through WireGuard:
players only reach the containers of the game they are in.

<p align="center">
  <img src="docs/images/game-running.png" alt="A running game: machine credentials, flag submission, leaderboard and defeat log" width="640">
</p>

## Features

- **Create and start games** – pick challenges, form teams from your friends;
  on start every team gets its own container with a generated flag and its own
  root password.
- **Isolation per game** – a dedicated Docker network (`10.200.x.0/24`) and
  firewall rules per game, reachable only through each player's personal
  WireGuard tunnel.
- **One-click VPN config** – every player downloads their WireGuard config
  straight from the browser.
- **Points and scoreboard** – a captured flag earns the challenge's points and
  knocks the other team out; the last team standing wins.
- **Automatic monitoring** – every 30 seconds the platform checks each
  container's flag, service availability and the challenge's healthcheck
  script; breaking your service gets you disqualified (−50 points).
- **Self-healing VPN** – after the WireGuard container restarts, the backend
  restores peers, routes and firewall rules of all running games on its own.
- **Friends** – friend requests, a friends list and a scoreboard of your
  friends.

## Architecture

```mermaid
flowchart LR
    browser["Browser"] -->|HTTP| frontend["Frontend<br/>Vue 3 + nginx"]
    frontend -->|/api| backend["Backend<br/>Spring Boot"]
    backend --> db[("PostgreSQL")]
    backend -->|Docker socket| docker["Docker"]
    docker --> challenges["Challenge containers<br/>one network per game"]
    backend -->|token-protected API| manager["VPN manager<br/>(Flask, iptables)"]
    player["Player"] -->|WireGuard tunnel| wg["WireGuard server"]
    wg -->|own game only| challenges
    manager --- wg
```

The browser only talks to the frontend; nginx forwards `/api/` to the backend,
which is not published itself. The backend drives Docker directly and has the
VPN manager inside the WireGuard container set the firewall rules that limit
every player to the network of their game. Details:
[docs/architecture.md](docs/architecture.md).

## Challenges

| Challenge | Description | Difficulty | Points |
|---|---|---|---|
| `ping-me` | network diagnostics website | 1 | 100 |
| `note-keeper` | note-taking app | 1 | 100 |
| `leaky-blog` | personal blog | 1 | 100 |

Every challenge is a Docker image with a web service (port 80) and SSH
(port 22). The three are examples; new ones are added through Docker labels:
[docs/challenges.md](docs/challenges.md),
[docs/creating-challenges.md](docs/creating-challenges.md).

## Quick start

**Requirements:** a Linux host with Docker and Docker Compose (WireGuard needs
the host's kernel module).

1. Create the configuration:

   ```bash
   cp env-example .env
   ```

2. Replace **every** placeholder in square brackets in `.env`:

   | Variable | Meaning |
   |---|---|
   | `PASSWORD` | database password |
   | `VPN_MANAGER_TOKEN` | shared secret of backend and VPN manager, e.g. `openssl rand -hex 32` |
   | `VPN_SERVER_ENDPOINT` | address players connect to, as `host:port`; the port must equal `WIREGUARD_PORT` |
   | `FRONTEND_PORT`, `WIREGUARD_PORT`, `ADMINER_PORT` | ports, default `80`, `51820`, `8081` |

   ⚠️ Don't use a trivial database password (e.g. `1234`); depending on the
   version the container may refuse to start. The chosen ports must be free.

3. Build the challenge images (Compose does not build them):

   ```bash
   for c in ping-me note-keeper leaky-blog; do docker build -t "$c" "images/$c"; done
   ```

4. Start:

   ```bash
   docker compose up -d --build
   ```

   The platform is then reachable at `http://<host>:<FRONTEND_PORT>`.

5. Stop: `docker compose down`. The data is kept;
   `docker compose down -v` deletes the database as well.

Only the frontend and the WireGuard port are open to the outside. Adminer
(`127.0.0.1:8081`) and PostgreSQL (`127.0.0.1:5432`) listen on localhost only.

## How a game works

1. **Register** and log in.
2. **Download your VPN config** and import it into WireGuard.
3. **Add friends** – the creator of a game assigns friends to teams and starts
   the game.
4. **Attack and defend:** secure your own container over SSH, attack the
   others through the VPN.
5. **Submit flags** – the last team standing wins.

<p align="center">
  <img src="docs/images/game-over.png" alt="A finished game: the winner, the final leaderboard and a defeat log with a disqualification" width="640">
</p>

In detail: [docs/game-lifecycle.md](docs/game-lifecycle.md). Guides for
players are in the [wiki](https://github.com/chris-pa21/hack-and-seek/wiki).

## Development and tests

```bash
# Backend on the host: database in Docker, backend locally
docker compose up database -d
cd has-backend && cp env-example .env   # fill in the values
./gradlew bootRun

# Tests
cd has-backend && ./gradlew test        # 159 tests, H2 in memory
pytest has-vpn                          # 39 tests for the VPN manager
cd has-frontend && npm run cy:run       # 79 Cypress e2e tests, API stubbed
```

More: [docs/development.md](docs/development.md).

## Project layout

| Path | Content |
|---|---|
| `has-backend/` | Spring Boot 3.5, Java 21 – REST API, game logic, Docker control |
| `has-frontend/` | Vue 3, Pinia, Tailwind CSS 4, Vite – web UI, Cypress tests |
| `has-vpn/` | WireGuard server and VPN manager (Flask) for the firewall rules |
| `images/` | challenge images `ping-me`, `note-keeper`, `leaky-blog` |
| `docs/` | technical documentation, earlier version in `docs/archive/` |

## Known limitations

Deliberate trade-offs for use at a school:

- Players' WireGuard keys are generated on the server and stored in the
  database – convenient for players, but a database leak would expose every
  tunnel.
- Allocation of VPN addresses and game subnets is not protected against
  concurrent requests; not an issue at school scale.
- When the WireGuard container starts, forwarding is open for about a second
  until the VPN manager initialises the firewall.

Full list: [docs/known-limitations.md](docs/known-limitations.md).

## Team

| Name | Role |
|---|---|
| Christian Parushev | Project lead, Vue frontend |
| Andreas Maurer | VPN (WireGuard) |
| Florian Andrä | Container orchestration |
| Yunus Eren | Spring backend |
| Felix Bayerl | Database |

<sub>Created as a diploma thesis at TGM.</sub>

## License

[MIT](LICENSE) © 2025–2026 Christian Parushev, Andreas Maurer, Florian Andrä,
Yunus Eren, Felix Bayerl
