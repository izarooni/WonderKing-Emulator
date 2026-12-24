#pragma once

// Lets the client connect to domain names, such as IP=play.example.com in info.ini. It passes every address to inet_addr,
// which only reads numeric ones. Call it from DllMain, before any game code has run.
void hookDomains();
