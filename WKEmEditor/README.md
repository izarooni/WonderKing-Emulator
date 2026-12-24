# WKEm editor

A web page for viewing and changing the data files of WonderKing: maps, NPCs, monsters, items, skills, quests, shops,
interface windows, animations, pictures and sounds. It runs only on this computer.

Needs [Node.js](https://nodejs.org) 22 or newer, nothing else. Double-click `start.bat`, or run

```
node server/main.js            http://localhost:4780
node server/main.js --dry      everything works except saving and deploying
```

The folders are `../value` and `D:/WonderKingUS`. For others, create `config.json` next to this file:

```json
{ "valueDir": "../value", "clientDir": "D:/WonderKingUS", "port": 4780 }
```

## Where changes go

1. **Editing** changes nothing on disk. Undo and redo work across all sections (Ctrl+Z, Ctrl+Y).
2. **Save** (Ctrl+S) writes data files to `value/`. Pictures and sounds aren't part of the server, they go to `work/overlay`.
   Restart the server to load the new files.
   The value folder can have the original, encrypted files of the game or decrypted ones. The editor recognizes it and
   saves files the same way. Mixing both isn't possible.
3. **Deploy to game** copies the saved files into the game folder, encrypted where the game needs it. It lists them first. Close the
   game before.

Every file that is overwritten is copied to `work/backup` before: `original/` has the very first version, the other folders one
version for each save. `saved/` belongs to step 2 and `game/` to step 3. To go back, copy a file from there.

Start the game with `Load.exe`. `NewLoad.exe` is the old updater, it knows a hash of every file and may refuse or replace changed ones.

## Good to know

- Lists: Ctrl+C, Ctrl+X, Ctrl+V, Ctrl+D (duplicate), Del, Shift and Ctrl for several, right-click for a menu. Ctrl+K finds anything by name.
- The button with the moon or sun switches between light, night, and the setting of the computer.
- "All files" has every file as tables, or in a hex editor if the format isn't known.
- Fields nobody could explain are hidden in the sections, and shown under "All files" with names like `unk60`. Labels with "Guess" in
  their tooltip come from the values, not from the client's code.
- The client has fixed limits, for example item ids below 6500. The editor refuses what it can't load.
- What a mission needs to be cleared is in the server's `quests.ini`, and which music a map has is inside of the client.

How it works inside, and how to add a format or a section: [FORMATS.md](FORMATS.md). Tests: `node --test`, they need the game files.
