# Creating challenges

How to build a new challenge for Hack & Seek. The labels and what the backend
sets on start are listed in [challenges.md](challenges.md); this page is about
the process.

The included challenges (`ping-me`, `note-keeper`, `leaky-blog`) are
examples. Their solutions are in the public repository; for a real game it is
best to build new ones the players don't know yet.

## What makes a good challenge

In attack-defense every challenge is both a target and your own server: a
team defends its container and attacks the others, which may run the same or
a different challenge. That leads to a few rules:

- **The vulnerability must be patchable.** A team should be able to find and
  fix it without shutting the service down. Good candidates are flaws in code
  or configuration, such as missing input validation, overly generous file
  permissions or weak credentials.
- **The service needs a real function** that `healthcheck.sh` can check.
  Whoever "patches" by removing the function should get caught.
- **The flag sits where you get after breaking in**, but not openly in the
  web directory. The way to the flag is the actual task.
- **Several paths are good.** Two or three vulnerabilities of different
  difficulty make the game more interesting than everybody hunting the same
  bug.
- **Stay small:** the container has 128 MB RAM and half a CPU.
- **Port 80 must answer HTTP.** The monitoring always requests
  `http://localhost:80/` and disqualifies the team if it does not get a status
  of 200–399, whatever the challenge is about.

## Challenges without a web service

The HTTP check on port 80 cannot be switched off yet. If the vulnerable
service is something else, for example an FTP or SSH service, the challenge
still needs a web server on port 80:

- Run a small web server next to the real service, e.g. nginx with a static
  page that describes the challenge ("FTP service on port 21").
- Check the real service in `healthcheck.sh`, e.g. with
  `curl -s ftp://localhost/ > /dev/null || exit 1` or a test login.
- Defenders must keep the web server running too, otherwise they are
  disqualified even if the real service works.

Making the HTTP check optional through an image label is an open to-do, see
[known-limitations.md](known-limitations.md#every-challenge-needs-a-web-server-on-port-80).

## Step by step

### 1. Create the folder

The easiest way is to copy an existing challenge and rename it:

```bash
cp -r images/ping-me images/<name>
```

```
images/<name>/
├── Dockerfile
├── entrypoint.sh
├── healthcheck.sh
└── html/
```

### 2. Write the Dockerfile

```dockerfile
FROM ubuntu:22.04
ENV DEBIAN_FRONTEND=noninteractive

LABEL type="challenge"
LABEL flag_path="/home/<user>/flag.txt"
LABEL points="100"
LABEL difficulty="1"

# web server, SSH for the defenders, curl for the monitoring
RUN apt-get update && apt-get install -y \
    openssh-server nginx curl \
    && rm -rf /var/lib/apt/lists/*

# SSH: defenders log in as root; the backend sets the password
RUN mkdir /run/sshd \
    && echo "root:placeholder" | chpasswd \
    && sed -i 's/#PermitRootLogin.*/PermitRootLogin yes/' /etc/ssh/sshd_config \
    && printf 'MaxAuthTries 3\nLoginGraceTime 20\n' >> /etc/ssh/sshd_config

# user who owns the flag
RUN useradd -m -s /bin/bash <user> \
    && echo "flag{placeholder}" > /home/<user>/flag.txt \
    && chown <user>:<user> /home/<user>/flag.txt \
    && chmod 400 /home/<user>/flag.txt

COPY html/ /var/www/html/
COPY entrypoint.sh /entrypoint.sh
COPY healthcheck.sh /healthcheck.sh
RUN chmod +x /entrypoint.sh /healthcheck.sh

EXPOSE 22 80
ENTRYPOINT ["/entrypoint.sh"]
```

What matters:

| Point | Why |
|---|---|
| `type="challenge"` | without the label the image is not offered |
| `flag_path` | absolute path, only `A–Z a–z 0–9 . _ / -`; otherwise the backend writes the flag to `/home/flag.txt` |
| flag file already in the image | the backend only overwrites the content; owner and permissions come from the Dockerfile. That is how you decide who may read the flag. |
| `curl` | the monitoring uses it to call `http://localhost:80/` inside the container |
| SSH with root login | defenders need access to their own container; the password in the Dockerfile is only a placeholder |
| service not running as `root` | otherwise the flag is readable right after the first break-in and there is no second step |
| no real secrets | the image is in the repository and readable by everyone |

### 3. `entrypoint.sh`

Starts the services; SSH runs in the foreground and keeps the container alive:

```bash
#!/bin/bash
nginx
exec /usr/sbin/sshd -D
```

If the service needs more processes (e.g. PHP-FPM), start them before that.

### 4. `healthcheck.sh`

The monitoring runs the script inside the container every 30 seconds and gives
it 5 seconds. Exit code `0` = fine, anything else disqualifies the team. The
script should check:

1. that the required processes run,
2. that the service answers,
3. that the **function** is still there, i.e. what a user does with the
   service.

```bash
#!/bin/bash
pgrep nginx > /dev/null 2>&1 || exit 1
RESPONSE=$(curl -s -o /dev/null -w '%{http_code}' http://localhost:80/)
[ "$RESPONSE" -ge 200 ] && [ "$RESPONSE" -lt 400 ] || exit 1
# check the function, e.g. that a page returns the expected content
curl -s http://localhost:80/ | grep -q "<expected text>" || exit 1
exit 0
```

Don't be too strict: a clean patch must not break the healthcheck. Check the
behaviour for normal users, not the exact code.

### 5. Build and test locally

```bash
docker build -t <name> images/<name>
docker run -d --name test-<name> <name>

# the healthcheck must pass
docker exec test-<name> /healthcheck.sh && echo "healthcheck ok"

# look at the web service
docker exec test-<name> curl -s http://localhost:80/ | head

# exploit the vulnerability yourself, then clean up
docker rm -f test-<name>
```

### 6. Test in a game

1. Create a game with two teams and the new challenge in the UI and start it.
2. Attack the other container over the VPN and submit its flag.
3. Patch your own container over SSH and wait at least a minute: the
   monitoring must not disqualify the team.

## Checklist

- [ ] label `type="challenge"` and a valid `flag_path`
- [ ] flag file in the image with the intended permissions
- [ ] a web server answers on port 80 with 200–399 (required, even if the vulnerable service is not a web service)
- [ ] `curl`, `openssh-server`, `PermitRootLogin yes`
- [ ] `entrypoint.sh` and `healthcheck.sh` executable
- [ ] healthcheck checks the function, not just the process
- [ ] vulnerability is exploitable **and** patchable without breaking the healthcheck
- [ ] no real passwords or secrets in the image
- [ ] test images deleted after trying them out (`docker rmi <name>`), otherwise they show up in the challenge list
