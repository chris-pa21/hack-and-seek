# has-vpn

The platform's WireGuard server, extended with the VPN manager.

| File | Content |
|---|---|
| `Dockerfile` | builds on `linuxserver/wireguard`, installs Flask and starts the VPN manager as an additional service in the container |
| `vpn-manager.py` | small Flask API on port 9999 (not published) that the backend uses to set the iptables rules: which player may reach which game network |
| `test_vpn_manager.py` | tests for the VPN manager; no `iptables` command is run |

```bash
pytest has-vpn          # from the repository root, needs flask and pytest
```

The container is started through `docker-compose.yml` (service
`wireguard-server`, container name `has-wireguard-server`). The server keys
live in `config/server/` on the host.

How keys, firewall rules and the recovery after a restart work:
[docs/vpn-and-isolation.md](../docs/vpn-and-isolation.md).
