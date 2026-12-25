// A Wi-Fi ELM327 on your computer: the ELM327 emulator (elm_emu.h) in front of OWIS's simulated car, on TCP.
// Point the app at it (Connect ▸ ELM327 ▸ Wi-Fi ▸ this computer's IP, port 35000) to test the whole ELM path
// (AT setup, headers, flow control, multi-frame answers, K-line init) without an adapter or a car.
//   tools/elm-sim/run.sh [port] [--stn] [--clone] [--dead] [--hang]
#include "engine/sim.h"
#include "elm_emu.h"
#include <arpa/inet.h>
#include <netinet/in.h>
#include <netinet/tcp.h>
#include <sys/socket.h>
#include <unistd.h>
#include <cstdio>
#include <cstring>

int main(int argc, char **argv) {
    int port = 35000; bool stn = false, clone = false, dead = false, hang = false;
    for (int i = 1; i < argc; i++) {
        if (!strcmp(argv[i], "--stn")) stn = true; else if (!strcmp(argv[i], "--clone")) clone = true; else if (!strcmp(argv[i], "--dead")) dead = true; else if (!strcmp(argv[i], "--hang")) hang = true; else port = atoi(argv[i]);
    }
    int srv = socket(AF_INET, SOCK_STREAM, 0); int one = 1; setsockopt(srv, SOL_SOCKET, SO_REUSEADDR, &one, sizeof one);
    sockaddr_in a{}; a.sin_family = AF_INET; a.sin_port = htons(port); a.sin_addr.s_addr = INADDR_ANY;
    if (bind(srv, (sockaddr *)&a, sizeof a) < 0 || listen(srv, 1) < 0) { perror("bind"); return 1; }
    printf("ELM327 emulator (%s) for the OWIS simulated car on port %d\n", stn ? "STN / vLinker" : clone ? "cheap clone" : "ELM327 v1.5", port);
    fflush(stdout);
    for (;;) {
        int c = accept(srv, nullptr, nullptr); if (c < 0) continue;
        setsockopt(c, IPPROTO_TCP, TCP_NODELAY, &one, sizeof one);
        printf("client connected\n"); fflush(stdout);
        sim::SimBus car; car.open();
        pt::ElmEmu emu(car); emu.stnChip = stn; emu.clone = clone; emu.hang = hang; if (dead) { emu.deadAfter = 5; emu.name = "ELM327 v2.1"; emu.garbledAti = true; }   // the adapter works, the car does not answer
        emu.replyId = [&car](uint32_t tx) { auto it = car.car.resp.find(tx); return it == car.car.resp.end() ? 0u : it->second; };
        uint8_t buf[512]; std::string line;
        for (;;) {
            ssize_t n = recv(c, buf, sizeof buf, 0); if (n <= 0) break;
            for (ssize_t i = 0; i < n; i++) { if (buf[i] == '\r') { printf("> %s\n", line.c_str()); fflush(stdout); line.clear(); } else line += (char)buf[i]; }
            emu.write(buf, (int)n);
            pt::sleepMs(15);                                // a real adapter is never instant
            int m; uint8_t o[4096]; while ((m = emu.read(o, sizeof o, 0)) > 0) send(c, o, m, 0);
        }
        close(c); printf("client gone\n"); fflush(stdout);
    }
}
