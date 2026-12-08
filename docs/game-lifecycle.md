# Game lifecycle

How a game runs from creation to the end, how points are awarded and who may
do what. The services are described in [architecture.md](architecture.md), the
VPN in [vpn-and-isolation.md](vpn-and-isolation.md).

## Overview

```mermaid
stateDiagram-v2
    [*] --> Lobby: POST /create
    Lobby --> Running: POST /start (creator)
    Running --> Finished: one team left
    Running --> Finished: POST /stop (creator)
    Finished --> Deleted: every player called POST /dismiss
    Deleted --> [*]
```

| State | Recognised by | What exists |
|---|---|---|
| Lobby | `started_at` empty | game and teams in the database |
| Running | `started_at` set, `finished_at` empty | additionally network, containers, VPN rules |
| Finished | `finished_at` set | only the database rows with the result |

## 1. Create

`POST /api/games/create` with a name and a list of teams. Every team has a
name, a list of players and a challenge. In the UI the creator picks the
players from their friends (and can add themselves).

- The challenge must be one of the offered challenge images (label
  `type=challenge`). Otherwise any image on the host could be started, so the
  backend rejects unknown names with `400`.
- Teams are stored as `<name>_game<id>`, so equally named teams of different
  games do not collide.
- The creator is stored as `created_by`.

## 2. Start

`POST /api/games/{id}/start`, only by the creator and only if the game has
not been started and has teams. First the backend checks that the VPN server
answers; if not, the start is refused with `503` and nothing is created.
Starting is **all or nothing**: a game is only fair if every team has a
container its players can reach. If any step fails, including the VPN steps,
the backend removes the firewall rules, detaches WireGuard and deletes the
containers and the network again; the game stays in the lobby.

```mermaid
sequenceDiagram
    actor C as Creator
    participant B as Backend
    participant D as Docker
    participant W as WireGuard / VPN manager
    C->>B: POST /api/games/{id}/start
    B->>D: network net_game<id> (next free 10.200.x.0/24)
    loop for every team
        B->>D: start container from the challenge image
        B->>D: write flag to flag_path, set root password
        B->>W: ensure every player's VPN keys and peer
    end
    B->>B: set started_at
    B->>D: attach WireGuard to net_game<id>
    B->>W: firewall rule per player: 10.8.19.x → 10.200.x.0/24
    B-->>C: game running
```

Every challenge container gets:

| What | Value |
|---|---|
| Flag | `HAS{` + 32 random hex characters + `}`, written to the image's `flag_path` label |
| Root password | 24 random characters (`SecureRandom`), set with `chpasswd` |
| Points | from the `points` label, default 100 |
| Resources | 128 MB RAM, 0.5 CPU, restart policy `unless-stopped` |
| Network | only the game's network |

In the game view players see the IP addresses of all team containers and get
the root password and IP of their **own** container from
`GET /api/games/{id}/credentials`.

## 3. Play

- **Defend:** players log in to their own container as `root` over SSH and
  close the vulnerabilities. The service has to keep running, otherwise the
  monitoring steps in.
- **Attack:** through the WireGuard tunnel they reach the containers of the
  other teams in the same game (web service on port 80, SSH on port 22) and
  look for their flag.
- **Submit a flag:** `POST /api/games/{id}/submit-flag` with
  `{"flag": "HAS{...}"}`.

### Points

A flag submission is rejected if

- the game is already finished,
- the player is in no team of this game,
- their team is already defeated,
- the flag matches no container of the game ("Invalid flag"); this also
  covers a flag that was already captured, because the defeated team's
  container is removed together with its flag,
- it is their own team's flag.

On a valid submission

1. it is stored in `flag_submission` (the defeat log,
   `GET /api/games/{id}/defeat-log`, is built from it),
2. the attacking team and **every one of its players** get the challenge's
   points,
3. the other team is defeated; its container is stopped and removed,
4. the game ends if only one team is left; that team wins.

Player points count across games and appear on the scoreboard.

## Monitoring

`MonitoringService` checks **every 30 seconds** each container of running
games that is not disqualified yet. The checks run with `docker exec` inside
the container itself, each with a 5-second timeout:

| # | Check | Passes if |
|---|---|---|
| 1 | Flag integrity | `cat <flag_path>` returns exactly the assigned flag |
| 2 | Services available | every service in the image's `service_check` label answers: `http:<port>` with 200–399, `tcp:<port>` accepts a connection (default `http:80`; `none` skips this check) |
| 3 | Functionality | the challenge's `/healthcheck.sh` exits with code 0 |

Every result is stored in `sla_event`. The first failed check
**disqualifies** the team:

- −50 points for the team and for every one of its players,
- the team counts as defeated, its container is removed,
- if only one team is left afterwards, the game ends with that winner.

This punishes what attack-defense forbids: deleting the flag, shutting the
service down or "patching" it so it no longer works. What `healthcheck.sh`
checks is described in [challenges.md](challenges.md).

> **Limitation:** since the checks run inside the container where the team
> has root, a team could replace `curl` or `healthcheck.sh` with versions that
> always report success and then shut the service down. See
> [known-limitations.md](known-limitations.md#monitoring-runs-inside-the-teams-container).

## 4. End

A game ends in one of two ways:

- **automatically** when a flag or a disqualification leaves only one team;
- **manually** through `POST /api/games/{id}/stop` by the creator. The winner
  is then the undefeated team with the most points; on a tie there is no
  winner.

On ending, the backend sets `finished_at` and the winner and tears the game
down in this order:

1. remove the players' firewall rules (best effort: if the VPN manager is
   unreachable, the teardown continues anyway, because the manager flushes all
   rules when it starts again),
2. detach WireGuard from the game network,
3. delete containers and network.

The order matters: Docker does not delete a network WireGuard is still
attached to.

## 5. Leave and delete

`POST /api/games/{id}/dismiss` removes the calling player from a **finished**
game, for example to drop it from their own list.

- If the creator leaves, a remaining player takes over the role.
- Once nobody is left, the game is deleted.

## Permissions

| Action | Endpoint | Who |
|---|---|---|
| create a game | `POST /create` | every logged-in user |
| list own games | `GET /` | everyone, sees only games they created or play in |
| view a game | `GET /{id}` | creator and players of the game |
| start, stop | `POST /{id}/start`, `/stop` | creator only |
| submit a flag | `POST /{id}/submit-flag` | creator and players; points only for players in a team |
| defeat log | `GET /{id}/defeat-log` | players of the game only |
| credentials | `GET /{id}/credentials` | players only, for their own container only |
| leave a game | `POST /{id}/dismiss` | creator and players, finished games only |

Other users get `403`, unknown games `404`. Game responses never contain flags
or root passwords.
