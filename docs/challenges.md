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

## What a challenge consists of

A challenge is a Docker image with the label `type="challenge"`, a few more
optional labels (`flag_path`, `points`, `difficulty`, `service_check`), an
executable `/healthcheck.sh` and its vulnerable service. On game start the
backend writes a random flag into it and sets a random root password; every
30 seconds the monitoring checks the flag, the declared services and
`healthcheck.sh`.

The full reference of labels, files and required tools is in
[creating-challenges.md](creating-challenges.md#what-a-challenge-needs).

## Adding your own challenge

Step by step in [creating-challenges.md](creating-challenges.md).
