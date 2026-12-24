# WKEmProxy

A 32-bit `dinput8.dll` for the WonderKing client. One DLL replaces two older ones in the game folder:

| Old file | What it did | Here |
|---|---|---|
| `dinput8.dll` (WonderKingRPC, 2020, source lost) | Discord presence; forwarded to `proxy.dll` | `src/discord_presence.cpp`, `src/game_state.cpp` |
| `proxy.dll` (OrionDLL, 2019, third party) | DirectInput wrapper with raw mouse input that was never active | not needed; `src/dinput8_exports.cpp` forwards to the system DLL |

Everything is in this one DLL, including the console and bridge below.

## Console and bridge

`Load.exe` imports `d3d9.dll` before `dinput8.dll`, so `DllMain` can hook `Direct3DCreate9` in the system DLL
(`src/direct3d_hook.cpp`). When the game calls it, `Load.exe` has unpacked itself and the client's code is hooked too. Not
tried in the game yet. Press `~` in the game to open the console:

- **Console**: log, received chat (long lines wrap, new ones scroll down), and a line that sends chat text or a server command (`/whereami`); Up recalls earlier lines
- **Packets**: everything sent and received, with names, filter, pause and a hex view of the body
- **Send**: send a packet to the server, or make the client handle one as if it had arrived
- **Player**, **NPCs**: live values; NPCs can be labelled in the game picture
- **Hooks**: what is active

While it is open, the game gets no mouse, keyboard or controller input. Settings are in `wkemproxy.ini`.

Each hook compares 16 bytes of code first and stays off if they differ. The console then still opens and says why.

| Address | Hook |
|---|---|
| `0x427480` | `CGame::SendPacket`, before it encrypts |
| `0x418B70` | common dispatcher of all channel packets. It calls `sub_4BEA00` (opcodes 26, 46, 89, 147, 402), then `CGame::OnPacket` `0x455970`, then `CWvs::OnPacket` `0x4D8300`; hooking only the last two would miss the first group |
| `0x4D7FC0` | `CLogin::OnPacket`, login server packets |

Good to know:

- Received packets are logged when the client handles them. Those it queues while changing maps appear later, and movement
  packets it discards then do not appear.
- Opcodes 11 (login) and 18 (reconnect) are sent without `SendPacket` and are not logged. Opcode 25 (enter game) is, and it
  contains the password: mind that before sharing a packet log.
- "Sent" means the client passed it to its socket. It refuses some opcodes while changing maps, stunned or waiting.
- A wrong injected packet can crash the client. Access violations in the handler are caught and reported, but the client may be
  in a bad state afterwards.
- `wkemproxy_packets.txt` holds the names. After changing the server:
  `python tools/generate_packet_names.py <PacketOperations.java> wkemproxy_packets.txt`

### Bridge (the console connection)

Whether it is compiled is set by `WKEM_CONSOLE_CONNECTION` in `src/build_options.h`. With 0, the DLL has no code, text or
setting for it, whatever `wkemproxy.ini` says; the console itself still works, but the MCP server in `mcp/` cannot connect.

| Build | Connection |
|---|---|
| Visual Studio (`WKEmProxy.sln`) | the value in `src/build_options.h`, 0 by default |
| `build.bat` | always compiled; `cmake --preset release -DCONSOLE_CONNECTION=OFF` leaves it out |


TCP on `127.0.0.1:47800`, UTF-8, one JSON object per line. Off unless `[Bridge] enabled=1`, which the shipped file has. Any
program on this computer can connect, and there is no password.

`{"id":1,"method":"ping","params":{}}` gives `{"id":1,"result":{...}}` or `{"id":1,"error":"text"}`. A line that is not a JSON
object ends the connection, which also keeps web pages out.

| Method | Parameters | Result |
|---|---|---|
| `ping` | | `pong`, `pid`, `gameAvailable`, `consoleOpen`, `hooks` |
| `get_state` | | `inGame`, `mapId`, `characterId`, `name`, `player` {level, hp, ...}, `position` {x, y} |
| `list_npcs` | | `npcs` [{objectId, npcId, name, x, y, hp, maxHp}] |
| `get_packets` | `since`, `limit` 1-500 (100), `direction` sent/received/both, `opcode` | `packets` [{seq, time, direction, source, opcode, name, size, hex, truncated}], `next`, `paused`. Without `since`: the newest |
| `send_packet` | `opcode` 1-499, `hex`, `server` channel/login | `sent` |
| `inject_packet` | `opcode` 1-499, `hex`, `server` channel/login | `injected` |
| `run_command` | `text` | `sent` |
| `read_memory` | `address` (number or `"0x..."`), `length` 1-4096 | `address`, `hex` |
| `get_log` | `since` | `lines` [{seq, time, text}], `next` |

Everything that touches the game runs on its render thread before the next frame, and fails after 2 seconds without one. Bodies
over 4096 bytes are cut off in the log.

### Code

`src/console` is a static library with one attach point, `attachConsole(HMODULE, IDirect3D9*)` in `console.h`: `game.cpp` has
all addresses, `render.cpp` the Direct3D hooks, `input.cpp` the input hooks, `ui.cpp` the windows, `bridge.cpp` the socket.
`third_party` has unmodified copies of ImGui 1.84 WIP and Detours 4.0.1.

## Domain names

`info.ini` may have a domain, such as `IP=play.example.com`. The client passes every address to `inet_addr`, which only reads
numeric ones, so `src/domain_hook.cpp` hooks that function and looks up anything else in DNS (IPv4 only). The result is in the
console's log. Numeric addresses work as before.

- A domain that starts with `0` does not work: the client takes it for a missing address and uses `8.26.67.83`.
- `info.ini` is only for the login server. The address of the channels is `ip` in the server's `server.ini`, sent in a field of
  16 bytes, so use a numeric address there, or a domain of at most 15 characters.

## What was recovered from the old DLLs

Presence, updated every 5 seconds, Discord application `671910991755214869`, large image `icon`, text `by izarooni!`:

- in a channel: details `<name> - Lv.<level>`, state `In game channel <n>`
- otherwise: details `WonderKing`, state `Waiting to login`

| Address | Meaning |
|---|---|
| `0x990CB8` | character name, char[20]; first byte is 1 before entering the game |
| `0x7D4ECC4` | the text `Lv.%d` in the inventory window (`sub_541CB0`), only rewritten when that runs |
| `0x94B468` | `nPort`, u16, port of the channel (`sub_4C24F0`) |
| `0xA8859C` | local player object pointer, level at `+46820` |

Defects not carried over:

1. `free((void*)0x94B468)` every 5 seconds: a game variable was passed to `free`, which can corrupt the heap.
2. The level came from the inventory window's text, so it was stale until the next map load. Now read from the player.
3. The channel was `port - 10001`, wrong for every server but the first (15 ports per server). 
4. With `proxy.dll` missing, `DirectInput8Create` jumped to address 0. The system DLL is now loaded directly.
5. `LoadLibrary` and `ExitProcess` were called inside `DllMain`.
6. Presence was sent even if unchanged, and names were not converted to UTF-8 or escaped.
7. A `discord-<id>` URL handler was written to the registry on each start, for a join feature that did not exist.
8. `proxy.dll` made the whole game image writable and executable, returned success without doing anything for several
   `IDirectInput8` methods, and ignored the game's request to stop enumerating devices.

## Build

Visual Studio: open `WKEmProxy.sln` and build. Output: `build/vs/Release` or `build/vs/Debug`, with the two text files.

`build.bat` (Visual Studio with the C++ x86 tools). Output: `build/dinput8.dll`, `build/wkemproxy.ini`
and `build/wkemproxy_packets.txt`. From an x86 developer prompt, `cmake --preset release` works as well.

Tests: `build/proxy_tests.exe <path of dinput8.dll>`, and for the console
`build/console_tests.exe <full path of dinput8.dll> <scratch folder> [D:\WonderKingUS\Load_dump.exe]`. For a DLL without the console connection, add
`--no-connection` after the dump. With the dump, it runs the
client's real `SendPacket` and packet handlers in a test process, without starting the game or sending anything to a server.

## Install

Back up the game's `dinput8.dll`, then copy `build/dinput8.dll`, `build/wkemproxy.ini` and `build/wkemproxy_packets.txt` into the
game folder. `proxy.dll` is no longer loaded. To turn the console off, set `enabled=0` under `[Console]`.
