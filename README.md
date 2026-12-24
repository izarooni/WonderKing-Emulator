# WonderKing-Emulator
Developed using Java 11.    
This is just for experience and trying out different coding techniques. Not really sticking to any theme of naming conventions or structures.  
Hoping to make this project super simple and "plug and play" where anybody can download and start a server.  

**Game version:** WonderKing US, version 97 (from `LoadVer.dat`), with the `Load.exe` built on May 20, 2011.

## Features
**640 of 697 quests can be completed.** 20 more wait for [missions that aren't about killing monsters](#quest-missions). The other 37 can't be done with the original files, 13 of them are tests of the developers. They need quests, monsters or items that don't exist in the game.

| Feature | |
|---|---|
| **Maps** | 391 maps with portals, keys, warp NPCs and return to town |
| **Combat** | Monsters, damage in both directions, drops, death and respawn |
| **Characters** | Levels up to 150, stat points, job changes and advancements |
| **Skills** | Skill points, attacks, buffs, quick slots and key settings |
| **Items** | Equipment, using, dropping and sorting items, bags, warehouse |
| **Shops** | NPC shops, Item Mall with gifts, cash items, gifts for levels |
| **Players** | Parties with party board, guilds, friends, whispers, notes, trading |
| **More** | Mining, monster book with transformations, commands, in-game console |

Some values were only known by the original server, for example the experience needed for each level. Those are estimates.

## Ports
The socket ports used starts at `10001` which is the login server.  
Each channel also has it's own port which is calculated based on the channel ID and server ID.  
Both channel and server ID starts at 0   
```
10002 + (channelID + (serverID * 15))
``` 

## Gameplay
| Quests | Combat |
|---|---|
| ![Quests](images/gameplay/quest.gif) | ![Combat](images/gameplay/combat.gif) |
| **Skills and quick slots** | **NPC shops** |
| ![Skills](images/gameplay/skills.gif) | ![Shops](images/gameplay/shop.gif) |
| **Portals** | **Item Mall** |
| ![Portals](images/gameplay/portal.gif) | ![Item Mall](images/gameplay/item-mall.gif) |

## In-game console
[WKEmProxy](WKEmProxy) adds a developer console to the client, made with [Dear ImGui](https://github.com/ocornut/imgui). Press `~` to open it, even in the login screen.  
It shows the log and the packets, sends packets, and has information about the player and NPCs.

![The console in the login screen](images/game-screenshot.png)

## Quest missions
25 quests send the player into a mission map to do something there, for example to defeat a boss. The game files say which map it is, but not when the mission is cleared, only the original server knew that. So it's written down in [quests.ini](src/main/resources/quests.ini), one line for each mission map:
```ini
map id = monster id x kills, monster id x kills
```

### Example
Quest 44, "1st Adv. II: Swordsman", tells the player:

> Find Mark, the troublemaker who's hiding in the town, eliminate him and then go back to Zerald at WonderPlus Gas Station. Mark is inside the mission portal at Francis Town.

In the game files this quest has the mission map 11, and the monster Mark in that map has the id 185. So the mission is to kill monster 185 once in map 11:
```ini
[missions]
11 = 185x1
```
The line doesn't have to name the quest, because the quest already names the map:

1. The player accepts quest 44. The server knows from the game files that its mission is in map 11.
2. The player kills a monster in map 11. The server looks for active quests of the player with mission map 11 and finds quest 44.
3. The line for map 11 asks for one kill of monster 185. If it was Mark, the mission is cleared and the quest can be completed.

Two quests, 213 and 218, have the same mission map 921. One line would count for both.

### What is filled in
| Quests | |
|---|---|
| 15 | Filled in. Their texts say what to kill |
| 6 | Only suggestions, turned off: they ask to defend something for 5 minutes, protect or rescue someone, or don't say how many |
| 4 | Not possible with kills: two races, and bringing sheep home twice |

A kill counts for the player and for every living member of their party in the same map, like experience. This is the same for all other quests. Time limits of missions aren't checked.

### How to change it
1. Copy [quests.ini](src/main/resources/quests.ini) into the folder you start the server from. It's used instead of the built-in file.
2. To use a suggestion, remove the `;` in front of its number. For something else, look up the quest and the map in the [website](#website): it shows what the player is told and which monsters are in the map, with their ids.
3. Restart the server. When it starts, it logs the quests which still have no line.

`none` instead of monsters means that there is nothing to do in the map. Quest 232 has it because the quest itself already asks for the kill.

## Website
[WKEmEditor](WKEmEditor) is a website to view and edit the game files: maps with their NPCs, monsters, items, skills, quests, shops, the interface, pictures and sounds. It runs on your own computer, and neither the game nor the server has to be running.

![The map of Elgaill Town in the website](images/website.png)

### How to use it
1. Install [Node.js](https://nodejs.org) 22 or newer.
2. The website uses the `value` folder of this project and the game in `C:/WonderKingUS`. If your game is somewhere else, create `WKEmEditor/config.json`:
   ```json
   { "clientDir": "C:/Games/WonderKingUS" }
   ```
3. Double-click `WKEmEditor/start.bat`. The website opens at http://localhost:4780. Keep the black window open while you use it.
4. Choose a map, NPC, item or anything else on the left, or press `Ctrl+K` to search by name. In a map, click an NPC to see its shop and quests, or a monster to see its stats and drops.
5. Change what you want. Copy, cut, paste, duplicate and delete work with the usual keys or a right click, and `Ctrl+Z` takes back any change.
6. **Save** writes the changes to the `value` folder. Restart the server to load them.
7. **Deploy to game** copies the saved changes into the game folder. Close the game first, and start it with `Load.exe`.

Files are backed up to `WKEmEditor/work/backup` before they are overwritten. There is more in the [readme of the website](WKEmEditor/README.md).

### Music
Which music a map plays is fixed. It isn't in any `.dat` file but in a table inside of `Load.exe`, which has a number for every map. Number 2 is the file `sound/bgm002.mp3`.

- Maps without an entry in the table play number 3, and so do most new maps.
- Six maps, like Elgaill Town, have two songs and the game picks one of them by chance.
- To hear something else, open **Sounds**, select the file and choose **Replace…** with an MP3. This changes every map that uses the file.
- Giving a single map another song is only possible by changing `Load.exe`, which the website doesn't do.

The page of each map shows which files it uses and can play them.

## Game files
The server needs the `value` folder of the game, and also `SubSct1.dat` and `SubSct2.dat`, which are next to `Load.exe`. Without these two there are no quests. They can be inside of the `value` folder or one folder above it, like in the game.

The settings are in `server.ini`:
```ini
[data]
path = value
encrypted = true
```
| Setting | |
|---|---|
| `path` | The `value` folder. It can also be the one of the game, for example `D:/WonderKingUS/value`. Without this setting it's `value` in the folder you start the server from |
| `encrypted` | The game encrypts most of these files. `true` is for the original files and also used if the setting is missing, `false` is for decrypted files |

The [website](#website) works with both kinds. It recognizes which one the folder has and saves the files the same way.

## Developing
Only one argument is mandatory when starting your server.
```$xslt
-Dlog4j.configurationFile=log4j.xml
``` 
This creates a system property for our logging library so errors can be printed to a file leaving less clutter in our console.  
You will not see any logging without the configuration file and this property. 