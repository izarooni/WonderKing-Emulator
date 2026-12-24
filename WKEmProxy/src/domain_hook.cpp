#define _WINSOCK_DEPRECATED_NO_WARNINGS // inet_addr
#include "domain_hook.h"

#include <winsock2.h>
#include <ws2tcpip.h>
#include <detours.h>
#include <intrin.h>
#include <cstring>

#include "console/log.h"

namespace {
    decltype(&inet_addr) originalInetAddr = inet_addr;

    bool isGameCode(const void* address) {
        HMODULE module = nullptr;
        GetModuleHandleExA(GET_MODULE_HANDLE_EX_FLAG_FROM_ADDRESS | GET_MODULE_HANDLE_EX_FLAG_UNCHANGED_REFCOUNT,
            static_cast<const char*>(address), &module);
        return module && module == GetModuleHandleA(nullptr);
    }

    // INADDR_NONE if there is no such domain. Waits for the DNS server, which only happens while connecting.
    unsigned long resolve(const char* domain) {
        WSADATA data;
        int error = WSAStartup(MAKEWORD(2, 2), &data);
        if (error) {
            logLine("domain %s: Winsock error %d", domain, error);
            return INADDR_NONE;
        }
        unsigned long address = INADDR_NONE;
        addrinfo hints = {}, *results = nullptr;
        hints.ai_family = AF_INET; // the client has no IPv6
        hints.ai_socktype = SOCK_STREAM;
        error = getaddrinfo(domain, nullptr, &hints, &results);
        if (!error && results) {
            address = reinterpret_cast<const sockaddr_in*>(results->ai_addr)->sin_addr.s_addr;
            char text[INET_ADDRSTRLEN] = {};
            inet_ntop(AF_INET, &address, text, sizeof(text));
            logLine("domain %s: %s", domain, text);
        } else {
            logLine("domain %s: not found, error %d", domain, error);
        }
        if (results) freeaddrinfo(results);
        WSACleanup();
        return address;
    }

    unsigned long WSAAPI inetAddrHook(const char* text) {
        const void* caller = _ReturnAddress();
        unsigned long address = originalInetAddr(text);
        // 255.255.255.255 is a valid address with the same value as the error
        if (address != INADDR_NONE || !text || !*text || !strcmp(text, "255.255.255.255") || !isGameCode(caller)) return address;
        return resolve(text);
    }
}

void hookDomains() {
    DetourTransactionBegin();
    DetourUpdateThread(GetCurrentThread());
    DetourAttach(reinterpret_cast<void**>(&originalInetAddr), reinterpret_cast<void*>(inetAddrHook));
    LONG error = DetourTransactionCommit();
    if (error == NO_ERROR) logLine("domain names: enabled");
    else logLine("domain names: Detours error %ld", error);
}
