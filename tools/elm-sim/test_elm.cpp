// The app's ELM327 bus (elm_bus.h) against the ELM327 emulator in front of the simulated car, no adapter needed.
// Checks "response pending" (7F xx 78) on a clone that stops listening after it (seen on a BLE "ELM327 v1.5",
// 2026-12-13): the real answer must reach the request that asked for it, never the next one.
//   tools/elm-sim/test_elm.sh   ->  "ALL ELM TESTS PASSED"
#include "engine/sim.h"
#include "engine/engine.h"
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

// Looking for the car: a live one is found; with a dead bus the search ends early and says why; Stop ends it at once.
struct Search { int requests = 0; unsigned ms = 0; bool noBus = false; double volts = -1; std::string vin, how, errs, name; std::vector<uint32_t> asked; };
static Search search(const std::function<void(pt::ElmEmu &)> &setup, bool pressStop = false) {
    sim::SimBus car; car.open(); pt::ElmEmu emu(car);
    emu.replyId = [&car](uint32_t tx) { auto it = car.car.resp.find(tx); return it == car.car.resp.end() ? 0u : it->second; };
    setup(emu);
    std::atomic<bool> stop{false}; int idle = 0;
    pt::UsbPipe pipe;
    pipe.write = [&](const uint8_t *b, int n) { return emu.write(b, n); };
    pipe.read = [&](uint8_t *b, int n, int) { int got = emu.read(b, n, 0); if (!got) { pt::sleepMs(5); if (pressStop && ++idle > 20) stop = true; } return got; };
    pt::ElmBus elm(pipe); Search s; elm.onError = [&](const std::string &e) { s.errs += e + "\n"; };
    CHECK(elm.open()); s.name = elm.adapterVersion(); elm.searchMs = 200;   // 2 s in the app; the test need not wait
    pt::Engine en; std::vector<pt::PackInfo> none;
    elm.aborted = [&] { return stop.load(); };
    uint32_t t0 = pt::nowMs();
    elm.beginSearch(); s.volts = elm.volts;
    if (pressStop) { std::vector<uint8_t> r; if (elm.target(0x7E0, 0x7E8)) elm.xfer({0x22, 0xF1, 0x90}, r, 500); }
    else en.detectVehicle(elm, none, s.how);
    elm.endSearch(); s.ms = pt::nowMs() - t0;
    s.noBus = elm.noBus; s.vin = en.vin; s.requests = emu.requests; s.asked = emu.asked;
    // the adapter is in step again afterwards: the next command gets its own answer
    CHECK(elm.readVolts() == elm.volts);
    return s;
}
static void searches() {
    int before = fails;
    Search a = search([](pt::ElmEmu &) {});
    CHECK(a.vin == sim::DEMO_VIN && !a.noBus && a.volts == 12.4 && a.name == "ELM327 v1.5");
    // the clone of 2026-12-24: five silent requests, then CAN ERROR, and "..", "ELM327 v2.1" on ATI
    Search b = search([](pt::ElmEmu &e) { e.deadAfter = 5; e.name = "ELM327 v2.1"; e.garbledAti = true; });
    CHECK(b.noBus && b.vin.empty() && b.name == "ELM327 v2.1" && b.requests <= 6);
    Search c = search([](pt::ElmEmu &e) { e.deadAfter = 0; });                       // CAN ERROR at once
    CHECK(c.noBus && c.requests == 1);
    Search d = search([](pt::ElmEmu &e) { e.deadAfter = 999; e.supply = "0.2V"; });  // always NO DATA, no supply
    CHECK(d.noBus && d.volts == 0.2 && d.requests <= 5);
    int ext = 0; for (uint32_t x : d.asked) if (x > 0x7FF) ext++;
    CHECK(ext == 2);                                                                  // the 29-bit addresses are still tried
    Search e = search([](pt::ElmEmu &x) { x.supply = "?"; });
    CHECK(e.volts == -1 && e.vin == sim::DEMO_VIN);
    Search f = search([](pt::ElmEmu &x) { x.hang = true; });                          // never answers: bounded, not 9 s each
    CHECK(f.noBus && f.ms < 2500);
    Search g = search([](pt::ElmEmu &x) { x.hang = true; }, true);                    // Stop while a request hangs
    CHECK(g.ms < 1200 && !g.noBus && g.errs.empty());
    if (!g.errs.empty()) printf("%s", g.errs.c_str());
    printf("%-28s %s (dead bus: %d requests; never answers: %u ms; stop: %u ms)\n", "looking for the car", fails == before ? "ok" : "", b.requests, f.ms, g.ms);
}

int main() {
    searches();
    run(false, false);
    run(false, true);
    run(true, false);
    if (fails) { printf("%d FAILURE(S)\n", fails); return 1; }
    printf("ALL ELM TESTS PASSED\n");
    return 0;
}
