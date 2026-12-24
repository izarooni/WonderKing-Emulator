# WonderKing-Emulator
Developed using Java 11.    
This is just for experience and trying out different coding techniques. Not really sticking to any theme of naming conventions or structures.  
Hoping to make this project super simple and "plug and play" where anybody can download and start a server.  

**Game version:** WonderKing US, version 97 (from `LoadVer.dat`), with the `Load.exe` built on May 20, 2011.
 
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

## Developing
Only one argument is mandatory when starting your server.
```$xslt
-Dlog4j.configurationFile=log4j.xml
``` 
This creates a system property for our logging library so errors can be printed to a file leaving less clutter in our console.  
You will not see any logging without the configuration file and this property. 