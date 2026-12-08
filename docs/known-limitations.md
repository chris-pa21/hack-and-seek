# Known limitations

Hack & Seek is built for use at a school: one server, one trusted operator,
games with a handful of teams. Some decisions are deliberately kept simple for
that. This page lists them with their effect and a possible fix.

## Security

### Players' keys are stored in the database

- **What:** the backend generates the players' WireGuard key pairs itself and
  also stores the private key in the `player` table.
- **Why:** players download a ready config and don't have to create keys
  themselves.
- **Effect:** whoever reads the database has every player's tunnel access.
- **Fix:** generate the keys in the browser and send only the public key to
  the backend; the private key then never leaves the player's machine.

### Short open forwarding when WireGuard starts

- **What:** the WireGuard image adds its own `FORWARD … ACCEPT` rules when
  `wg0` comes up. Until the VPN manager sets the firewall to `DROP` shortly
  after, the container would forward tunnel traffic into all attached
  networks.
- **Effect:** a window of about one second on every start of the WireGuard
  container.
- **Fix:** ship a custom `server.conf` template without these rules through
  the Dockerfile.

### Challenge containers have internet access

- **What:** the game networks are normal Docker bridges (`internal=false`).
- **Effect:** games are still isolated from each other. From inside a
  container, however, the internet is reachable, so tools can be downloaded
  or captured data sent out.
- **Fix:** internal networks; packages a challenge needs then belong in the
  image.

### No HTTPS

- **What:** nginx serves the platform over HTTP, the session cookie is not
  `Secure`.
- **Effect:** fine on a school network; over the internet passwords and
  session cookies would travel in plain text.
- **Fix:** put a reverse proxy with TLS in front and mark the cookie `Secure`.

### Solutions of the example challenges are public

- **What:** source code and Dockerfiles of `ping-me`, `note-keeper` and
  `leaky-blog` are in the public repository.
- **Effect:** whoever knows the repository knows the vulnerabilities. The
  three are meant as examples; real games use new challenges
  ([creating-challenges.md](creating-challenges.md)).

## Fairness

### Monitoring runs inside the team's container

- **What:** all three checks (flag, availability, `healthcheck.sh`) run via
  `docker exec` inside the challenge container, where the defending team has
  root.
- **Effect:** a team could replace `healthcheck.sh` or `curl` with versions
  that always report success and then shut the service down without being
  disqualified.
- **Fix:** check from the outside, for example with a separate checker
  container in the game network that calls the service like a normal user.
  That would mean reworking the monitoring.

### Defeated players keep VPN access

- **What:** a defeated or disqualified team can no longer submit flags, but
  its players reach the game network until the game ends.
- **Effect:** they could keep disturbing the remaining containers without
  gaining anything themselves.

## Operation

### Sessions don't survive a backend restart

- **What:** login sessions live only in the backend's memory.
- **Effect:** after every backend restart everyone has to log in again.
  Running games are not affected.
- **Fix:** add Spring Session JDBC so sessions are stored in PostgreSQL.

### One stack per host

- **What:** the WireGuard container and the database volume have fixed names
  (`has-wireguard-server`, `has-db-data`) so the platform works regardless of
  the Compose project name.
- **Effect:** only one instance runs per host.

### No administrator role

- Games are managed only by their creator. There is no UI for a teacher to
  see or end all games; that is only possible directly through Docker and the
  database.

### Every challenge needs a web server on port 80

- **What:** the monitoring's availability check is hardcoded to
  `http://localhost:80/` for every container
  (`MonitoringService.checkServiceAvailability`). `healthcheck.sh` runs in
  addition to it, not instead.
- **Effect:** a challenge whose vulnerable service is not a web service (e.g.
  only FTP) is disqualified within 30 seconds unless it also runs a web
  server on port 80. The workaround is described in
  [creating-challenges.md](creating-challenges.md#challenges-without-a-web-service).
- **Fix (open to-do):** an optional image label, e.g. `http_check="false"`,
  that skips the HTTP check so `healthcheck.sh` alone decides whether the
  service works. Without the label the check stays on, so existing challenges
  are unaffected.

## Data and limits

### Address allocation without locking

- **What:** VPN addresses (`10.8.19.x`) and game subnets (`10.200.x.0/24`)
  are allocated as "highest so far plus one", without a lock or unique index.
- **Effect:** two simultaneous registrations could get the same address;
  practically impossible at school scale. There are also at most 253 players
  and 255 game networks existing at the same time.
- **Fix:** allocate within a transaction with a unique index and reuse free
  addresses.

### Deleted games leave rows behind

- **What:** when a game is deleted, its teams and monitoring results (`team`,
  `sla_event`) stay in the database.
- **Effect:** the database grows over time; nothing of it is visible.
