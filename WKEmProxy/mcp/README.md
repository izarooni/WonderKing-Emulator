# WKEm MCP server

Lets Claude Code (or any MCP client) look at the running server and game client, run commands and send packets. It is one
Python 3.12 script without dependencies, `wkem_mcp.py`, that talks over stdio to its client and over TCP to two bridges:

| Tools | Bridge | How to turn it on |
|---|---|---|
| `server_*` | WKEm, `127.0.0.1:47801` | `bridge = true` under `[console]` in WKEm's `server.ini`, then restart the server |
| `client_*` | WKEmProxy's console DLL, `127.0.0.1:47800` | `enabled=1` under `[Bridge]` in `wkemproxy.ini`, then restart the game |
| `opcodes` | none | looks up packet names in `opcodes.json` |

Either side may be off or restarted at any time; its tools then say so and work again once it is back. A request that lost
its connection is never repeated, because it may already have run.

## Register

Nothing is registered automatically. For Claude Code:

    claude mcp add wkem -- python <full path of this repository>/WKEmProxy/mcp/wkem_mcp.py

Options after the script: `--server-port`, `--client-port`, `--timeout` (seconds, 15 by default).

## Protocol of both bridges

One JSON object per line: `{"id":1,"method":"ping","params":{}}` is answered with `{"id":1,"result":...}` or
`{"id":1,"error":"text"}`. A line that isn't JSON ends the connection, so that a web page can't use a browser to reach a bridge.

- server: `ping`, `list_players`, `get_player {player}`, `list_commands`, `run_command {player, command}`,
  `get_log {since, limit}`, `send_packet {player, opcode, hex}`
- client: `ping`, `get_state`, `list_npcs`, `get_packets {since, limit, direction, opcode}`,
  `send_packet {opcode, hex, server}`, `inject_packet {opcode, hex, server}`, `run_command {text}`,
  `read_memory {address, length}`, `get_log {since}`

There is no password: every program on this computer can use a bridge while it is on. `run_command` on the server skips the
game master check. Passwords are masked in the server's log lines and in the login packets of `client_get_packets`, but
`client_read_memory` can still see whatever the game holds.

## Opcode names

After changing `PacketOperations.java` or adding packet handlers:

    python gen_opcodes.py

## Tests

    python test_wkem_mcp.py

They use fake bridges on random ports. To include a real server, start WKEm's `ConsoleTest` with the arguments `hold 60` in an
empty directory that has a copy of `value/`, and set `WKEM_REAL_SERVER_PORT=12901`.
