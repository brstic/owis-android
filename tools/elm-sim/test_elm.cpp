// The app's ELM327 bus (elm_bus.h) against the ELM327 emulator in front of the simulated car, no adapter needed.
// Checks "response pending" (7F xx 78) on a clone that stops listening after it (seen on a BLE "ELM327 v1.5",
// 2026-12-13): the real answer must reach the request that asked for it, never the next one.
//   tools/elm-sim/test_elm.sh   ->  "ALL ELM TESTS PASSED"
#include "engine/sim.h"
#include "elm_emu.h"
#include "elm_bus.h"
#include <cstdio>

static int fails = 0;
#define CHECK(c) do { if (!(c)) { printf("FAIL %s:%d  %s\n", __FILE__, __LINE__, #c); fails++; } } while (0)

static bool run(bool late, bool first) {
    sim::SimBus car; car.open();
    pt::ElmEmu emu(car); emu.pendingLate = late; emu.pendingFirst = first;
    emu.replyId = [&car](uint32_t tx) { auto it = car.car.resp.find(tx); return it == car.car.resp.end() ? 0u : it->second; };
    pt::UsbPipe pipe;
    pipe.write = [&](const uint8_t *b, int n) { emu.write(b, n); return n; };
    pipe.read = [&](uint8_t *b, int n, int) { return emu.read(b, n, 0); };
    pt::ElmBus elm(pipe); std::string errs; elm.onError = [&](const std::string &s) { errs += s + "\n"; };
    CHECK(elm.open());
    std::vector<uint8_t> r;

    // VIN from the gateway: a long (multi-frame) answer after "pending"
    CHECK(elm.target(0x710, 0x77A));
    bool ok = elm.xfer({0x22, 0xF1, 0x90}, r, 1500);
    CHECK(ok && r.size() == 20 && std::string(r.begin() + 3, r.end()) == sim::DEMO_VIN);
    // the next request gets its own answer, not a late one
    ok = elm.xfer({0x22, 0xF1, 0x87}, r, 1500);
    CHECK(ok && r.size() >= 3 && r[0] == 0x62 && r[1] == 0xF1 && r[2] == 0x87);
    CHECK(elm.odd == 0);

    // a routine after "pending": answered, and started once only
    CHECK(elm.target(0x714, 0x77E));
    CHECK(elm.xfer({0x10, 0x03}, r, 1500) && r[0] == 0x50);
    ok = elm.xfer({0x31, 0x01, 0x04, 0x50}, r, 1500);
    CHECK(ok && r.size() >= 4 && r[0] == 0x71 && r[2] == 0x04 && r[3] == 0x50);
    CHECK(car.car.ecus[0x714].resets == 1);                       // never sent twice
    ok = elm.xfer({0x22, 0xF1, 0x90}, r, 1500);
    CHECK(ok && r[0] == 0x62 && elm.odd == 0);
    if (!errs.empty()) printf("%s", errs.c_str());
    printf("%-28s %s\n", late ? "clone: pending, answer late" : first ? "pending + answer together" : "plain", fails ? "" : "ok");
    return true;
}

int main() {
    run(false, false);
    run(false, true);
    run(true, false);
    if (fails) { printf("%d FAILURE(S)\n", fails); return 1; }
    printf("ALL ELM TESTS PASSED\n");
    return 0;
}
