# VPN and isolation

How players reach the challenge containers through WireGuard and why they only
reach those of their own game. The course of a game is described in
[game-lifecycle.md](game-lifecycle.md).

## Basic idea

Isolation works on two levels:

1. **Docker:** every game has its own bridge network `net_game<id>`.
   Containers of different games cannot reach each other.
2. **Firewall in the WireGuard container:** the WireGuard container is
   attached to every running game network and could route anywhere. The
   `FORWARD` chain is therefore set to `DROP`, and the VPN manager allows each
   player exactly the subnet of their game.

```mermaid
flowchart LR
    a["Player A<br/>10.8.19.2"] -->|tunnel| wg
    b["Player B<br/>10.8.19.3"] -->|tunnel| wg
    wg["WireGuard container<br/>wg0 · FORWARD DROP"]
    wg -->|"A allowed"| g1["net_game1<br/>10.200.1.0/24"]
    wg -->|"B allowed"| g2["net_game2<br/>10.200.2.0/24"]
    wg -.->|"A blocked ✗"| g2
```

## Addresses

| Range | Use |
|---|---|
| `10.8.19.0/24` | WireGuard network. `10.8.19.1` is the server; every player permanently gets their own address from `10.8.19.2` up. |
| `10.200.0.0/16` | game networks, one `/24` per game (`10.200.1.0/24`, `10.200.2.0/24`, …). |

The player config routes exactly these two ranges through the tunnel
(`AllowedIPs = 10.8.19.0/24, 10.200.0.0/16`); the rest of the player's
traffic stays outside the VPN.

## Keys

WireGuard works with key pairs. The public key is derived from the private
one; only the private key is secret.

- **Every side has its own pair:** the server one, every player one.
- **The player config** holds the player's private key and the **server's**
  public key. The server key is therefore the same in every config and
  authenticates the server to the player.
- **The server** knows its own private key and the public keys of all
  players. Every player key is bound to exactly one address with
  `allowed-ips 10.8.19.x/32`. The firewall rules rely on this: a source
  address inside the tunnel belongs to exactly one player.
- Each side combines its own private key with the other side's public key
  (Diffie-Hellman) and gets the same shared secret, so every player tunnel has
  a different one.

### Where the keys come from

| Key | Created | Stored |
|---|---|---|
| Server | by the WireGuard image on first start | `config/server/` on the host (not in the repository) |
| Player | by the backend with `wg genkey` inside the WireGuard container | table `player` (`vpn_private_key`, `vpn_public_key`) |

The backend reads the server's public key from the running interface for
every config (`wg show wg0 public-key`), so nothing has to be configured. If
WireGuard is not running, the backend answers `503` instead of serving a
broken config.

If `config/server/` is deleted, the image creates a new server key pair on the
next start and every player has to download their config again.

### When a player is registered

`VpnService.ensureVpnConfig` assigns an address and a key pair if needed and
registers the player as a peer (`wg set wg0 peer … allowed-ips 10.8.19.x/32`
plus a route over `wg0`). This happens:

- on registration,
- on `GET /api/user/me` and on config download,
- on every game start, for all players,
- on the recovery after a restart (see below).

The call is idempotent and may happen any number of times.

### Downloading the config

`GET /api/user/me/vpn-config` returns the ready config of the **logged-in**
player; there is no parameter for other users.

```ini
[Interface]
PrivateKey = <player's private key>
Address = 10.8.19.x/32
MTU = 1280

[Peer]
PublicKey = <server's public key>
Endpoint = <VPN_SERVER_ENDPOINT>
AllowedIPs = 10.8.19.0/24, 10.200.0.0/16
PersistentKeepalive = 25
```

`MTU = 1280` keeps the tunnel packets small enough for connections that
carry less than 1500 bytes (DSL/PPPoE, DS-Lite, mobile networks). With
WireGuard's default of 1420 the encrypted packets are about 1500 bytes; on
such connections they are dropped without an error, because path MTU
discovery often fails for tunnelled UDP. Small packets still pass, so ping
and the challenge web pages work while SSH hangs at its first large packet
(`expecting SSH2_MSG_KEX_ECDH_REPLY`; the post-quantum key exchange of
current OpenSSH sends over 1 KB). This only shows up over the real internet,
not when client and server run on the same machine.

## VPN manager

A small Flask service (`has-vpn/vpn-manager.py`) that runs inside the
WireGuard container and sets its iptables rules. It listens on port 9999,
which is not published; only the backend calls it over the Compose network.

| Endpoint | Purpose |
|---|---|
| `GET /health` | status and the `instance` ID of this run (no token) |
| `POST /api/game/player` | `{playerIp, subnet}`: allow the player to reach the subnet |
| `DELETE /api/game/player` | `{playerIp, subnet}`: remove the grant |

### Protection

- **Token:** every call except `/health` needs the header `X-Manager-Token`
  with the `VPN_MANAGER_TOKEN` (constant-time comparison). This is necessary
  because the challenge containers could reach the manager over the game
  networks too. Without a token, or with the placeholder from `env-example`,
  the manager refuses to start.
- **No access from the tunnel:** port 9999 is blocked on `wg0`.
- **Strict input:** `playerIp` must be a single player address in
  `10.8.19.0/24` (not the network, broadcast or server address), `subnet` a
  `/24` inside `10.200.0.0/16`. Ranges like `0.0.0.0/0` are rejected. Commands
  run as argument lists, never through a shell.

### Firewall rules

On start the manager sets the base state:

```bash
iptables -F FORWARD
iptables -P FORWARD DROP
iptables -A FORWARD -m conntrack --ctstate ESTABLISHED,RELATED -j ACCEPT
iptables -t nat -A POSTROUTING -s 10.8.19.0/24 ! -o wg0 -j MASQUERADE
iptables -A INPUT -i wg0 -p tcp --dport 9999 -j DROP
```

Every player in every game adds two rules:

```bash
iptables -A FORWARD -s 10.8.19.x -d 10.200.y.0/24 -j ACCEPT
iptables -A FORWARD -s 10.200.y.0/24 -d 10.8.19.x -j ACCEPT
```

Grants are idempotent (`ensure_rule`: check with `-C` first, then `-A`). If a
grant were added twice, the single `-D` at the end of the game would leave
one rule behind and the player would keep access.

The `MASQUERADE` lets the containers send replies to players back through the
WireGuard container without knowing a route into the VPN network.

Until the manager has set this base state at container start, the image's
open rules apply for about a second; see
[known-limitations.md](known-limitations.md).

## Lifecycle in the VPN

| Event | What happens in the VPN |
|---|---|
| Game start | WireGuard is attached to `net_game<id>`, every player gets their two rules |
| Game end | remove the rules, detach WireGuard from the network, then delete the network |
| Player defeated | no change: they still reach the game but cannot submit flags any more |

## Recovery after a restart

Peers, routes and firewall rules only exist in the running WireGuard
container. A restart wipes them, and without countermeasures every player
would be locked out until the game ends.

- The VPN manager creates a random `INSTANCE_ID` on every start and returns
  it from `/health`.
- `VpnResyncService` polls it **every 15 seconds**. When it changes, it
  rebuilds everything for every running game from the database: attach the
  network, register peers and routes, set the rules.
- The ID is only remembered after full success; a failure is retried on the
  next run.
- After the backend starts, it always rebuilds once. That covers a WireGuard
  restart while the backend was down.
- In practice access is back about 20 seconds after the restart (up to 15 s
  until the next poll plus the WireGuard start). A player's client
  re-handshakes with the next packet it sends.

Since every step is idempotent, a rebuild never does harm.

### Why the state is not stored in WireGuard

Storing peers and rules in the WireGuard container's volume would be the
obvious choice. But the database already holds everything, and a second copy
drifts apart. Example: a game ends while WireGuard is down; removing the rules
fails, on the next start the stored copy would restore the grant, and the
players would regain access to a finished game. `wg0.conf` is also generated
and overwritten by the image itself.

## WireGuard container configuration

Relevant settings in `docker-compose.yml`:

| Setting | Why |
|---|---|
| `container_name: has-wireguard-server` | the backend runs `wg` in this container by name |
| `PEERS=0` | must be set, otherwise the image runs as a client. `0` means no pre-made peers, because they would take the player addresses `10.8.19.2`, `.3`, … |
| `INTERNAL_SUBNET=10.8.19.0/24` | the WireGuard network |
| `NET_ADMIN`, `SYS_MODULE`, `ip_forward=1` | required for WireGuard and iptables |
| `./config/server:/config` | server keys and `wg0.conf`, survives restarts |
