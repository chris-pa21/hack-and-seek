# Challenges

A challenge is a Docker image with a deliberately vulnerable service. On game
start every team gets its own container from the challenge chosen for it,
defends it and attacks the other teams' containers. How a game runs is
described in [game-lifecycle.md](game-lifecycle.md).

## Included challenges

| Challenge | Service | Difficulty | Points |
|---|---|---|---|
| `ping-me` | network diagnostics website (nginx, PHP) | 1 | 100 |
| `note-keeper` | note-taking app (nginx, PHP) | 1 | 100 |
| `leaky-blog` | personal blog (nginx) | 1 | 100 |

All are based on Ubuntu 22.04 and offer a web service on port 80 and SSH on
port 22. Their vulnerabilities are deliberately not described here.

> **Note:** the three challenges are examples that show how a challenge is
> built. Since the repository is public, their vulnerabilities can be read in
> the source code. That is not a problem: real games use new challenges, see
> [creating-challenges.md](creating-challenges.md).

## Building the images

Docker Compose does **not** build the challenges. They have to be built once
(and after every change); the image name is the name the challenge appears
under in the UI:

```bash
for c in ping-me note-keeper leaky-blog; do
  docker build -t "$c" "images/$c"
done
```

The backend finds every local image with the label `type=challenge`
automatically; no restart is needed.

## Structure of a challenge

```
images/<name>/
├── Dockerfile
├── entrypoint.sh     # starts the services, SSH in the foreground
├── healthcheck.sh    # checks that the service still works
└── html/             # content of the web service
```

### Labels

| Label | Required | Meaning |
|---|---|---|
| `type="challenge"` | yes | makes the image a challenge; without it the image is not offered and is rejected when a game is created |
| `flag_path` | recommended | absolute path the backend writes the flag to, e.g. `/home/admin/flag.txt`. If it is missing or unsafe (anything other than `A–Z a–z 0–9 . _ / -`, `..` or a trailing `/`), `/home/flag.txt` is used. |
| `points` | no | points for capturing the flag, default 100 |
| `difficulty` | no | difficulty shown in the UI, default 0 |
| `service_check` | no | services the monitoring checks for availability: a comma-separated list of `http:<port>` (must answer 200–399) and `tcp:<port>` (must accept a connection), at most 5, or `none`. Default `http:80`; an invalid value also means `http:80`. Example: `service_check="http:80,tcp:21"`. |

### What the backend sets on start

- **Flag:** a random `HAS{…}` flag, written as `root` to `flag_path`. A flag
  already in the image is overwritten; owner and permissions of the file stay
  as the Dockerfile set them.
- **Root password:** 24 random characters via `chpasswd`. The password in the
  Dockerfile is only a placeholder.
- **Limits:** 128 MB RAM, 0.5 CPU, restart policy `unless-stopped`, only the
  game's network.

### `entrypoint.sh`

Starts the services and keeps the container alive. The included challenges
start nginx (and PHP-FPM) in the background and `sshd -D` in the foreground:

```bash
#!/bin/bash
nginx
exec /usr/sbin/sshd -D
```

SSH is needed by the defenders: they log in as `root` with the password from
the game view. The Dockerfile therefore sets `PermitRootLogin yes`;
`MaxAuthTries 3` and `LoginGraceTime 20` slow down guessing the root password.

### `healthcheck.sh`

Lives in the image at `/healthcheck.sh` and must be executable. The monitoring
runs it inside the container every 30 seconds (timeout 5 s); exit code `0`
means "works", anything else disqualifies the team.

The script should check that the service **still does what it is for**, not
just that it runs. Otherwise teams could "patch" a vulnerability by switching
the feature off. Example from `note-keeper`:

```bash
#!/bin/bash
pgrep nginx   > /dev/null 2>&1 || exit 1
pgrep php-fpm > /dev/null 2>&1 || exit 1
RESPONSE=$(curl -s -o /dev/null -w '%{http_code}' http://localhost:80/)
[ "$RESPONSE" -ge 200 ] && [ "$RESPONSE" -lt 400 ] || exit 1
[ -d /var/www/notes ] || exit 1
exit 0
```

Independently of the script, the monitoring always checks that the flag is
unchanged at `flag_path` and that every service declared in `service_check`
answers (by default HTTP on port 80). The image needs `curl` for HTTP checks
and `bash` for TCP checks.

So a challenge is checked in three ways:

| Check | Defined by | Question |
|---|---|---|
| flag integrity | the platform | is the flag unchanged? |
| service availability | the platform, configured by `service_check` | do the declared services answer on their ports? |
| functionality | the challenge author, `healthcheck.sh` | does the service still do what it is for? |

## Adding your own challenge

Step by step in [creating-challenges.md](creating-challenges.md).
