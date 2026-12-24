#pragma once

// The switch for the console connection: the server on 127.0.0.1 that lets other programs (such as the MCP server in
// mcp/) control the in-game console.
//   0: it is not compiled at all. The DLL has no code, text or setting for it, whatever wkemproxy.ini says.
//   1: it is compiled, and [Bridge] in wkemproxy.ini turns it on or off.
// The in-game console itself works either way. Visual Studio uses the value below; build.bat always sets 1, see
// CMakeLists.txt.
#ifndef WKEM_CONSOLE_CONNECTION
#define WKEM_CONSOLE_CONNECTION 0
#endif
