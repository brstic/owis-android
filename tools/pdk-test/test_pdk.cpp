// The PDK 3000 functions (app/src/main/cpp/pdk/pdk.h) against a simulated control unit that keeps the real firmware's
// rules. No car, no private data:  tools/pdk-test/test_pdk.sh  ->  "ALL PDK TESTS PASSED"
// With PDK_DUMPS=<folder> it also decodes your own dumps (*EEprom*, *IntFl*) and prints what it finds.
#include "engine/json.h"
#include "engine/sim.h"
#include "pdk/eeprom_faults.h"
#include "pdk/pdk.h"
#include "pdk/pdk_sim.h"
#include <cstdlib>
#include <dirent.h>
#include <fstream>
#include <iterator>

static int fails = 0;
#define CHECK(c) do { if (!(c)) { printf("FAIL %s:%d  %s\n", __FILE__, __LINE__, #c); fails++; } } while (0)
static bool has(const std::string &s, const std::string &t) { return s.find(t) != std::string::npos; }
static bool balanced(const std::string &s) { int d = 0; bool q = false; for (size_t i = 0; i < s.size(); i++) { if (s[i] == '\\') { i++; continue; } if (s[i] == '"') q = !q; else if (!q && (s[i] == '{' || s[i] == '[')) d++; else if (!q && (s[i] == '}' || s[i] == ']')) d--; if (d < 0) return false; } return !d && !q; }

struct Rig {
    pdk::SimTcu tcu; bool rejected = false, stop = false; std::string text; std::vector<std::string> ev; std::atomic<int> mark{0}; pdk::Tool t;
    explicit Rig(int platform = 0) : t(tcu, platform) { t.fast = true; t.keyRejected = &rejected; t.mark = &mark; t.stopped = [this] { return stop; }; t.onText = [this](const std::string &s) { text += s + "\n"; }; t.onEvent = [this](const std::string &s) { ev.push_back(s); CHECK(balanced(s)); }; }
    int sent(uint8_t sid) const { int n = 0; for (auto &r : tcu.log) if (r[0] == sid) n++; return n; }
};

static void diagnosis() {
    Rig r; std::string j = r.t.diagnose(); CHECK(balanced(j));
    CHECK(has(j, "\"code\":\"P1731\"") && has(j, "\"code\":\"P1872\"") && has(j, "\"calibration\":true") && has(j, "\"present\":true"));
    CHECK(has(j, "\"name\":\"mileage at fault\",\"value\":\"123450\",\"unit\":\"km\""));
    CHECK(has(j, "\"name\":\"gearbox oil temperature\",\"value\":\"72\",\"unit\":\"\xC2\xB0" "C\""));                                  // its two flag bits are not part of the value
    size_t n = 0, p = 0; while ((p = j.find("mileage at fault", p)) != std::string::npos) { n++; p++; } CHECK(n == 2);   // padding not repeated
    CHECK(!r.sent(0x27));                                                                                              // reading faults needs no key
    CHECK(has(r.t.clear(), "\"ok\":true")); CHECK(has(r.t.diagnose(), "\"faults\":[]"));
    for (int plat : {1, 2}) { Rig b(plat); b.tcu.dtcs = {0x18, 0x70, 0x60}; std::string k = b.t.diagnose(); CHECK(balanced(k) && has(k, "teach-in") && has(k, "\"items\":[]")); }
    // every catalogue code and every freeze-frame list decodes inside its 14 bytes
    uint8_t ff[14]; memset(ff, 0xFF, 14); for (int i = 0; i < 24; i++) CHECK(!pdk::snapshot(i, ff).empty() && pdk::snapshot(i, ff).size() < 50);
    for (int i = 0; i < DTC_COUNT; i++) { std::string h = pdk::faultOf(DTC_TABLE[i].code, 0).hint; for (const char *w : {"TEACH-IN", "LIVE DATA", "DONOR", "[CLU]", "CHECK BLOCK", "(0x2"}) CHECK(!has(h, w)); }
    int km = 0; uint8_t pad[14] = {0x30, 0x39}; for (auto &it : pdk::snapshot(0, pad)) if (it.name == "mileage at fault") km++; CHECK(km == 1);
    CHECK(pdk::faultOf(0x1731, 0).known && !pdk::faultOf(0x1731, 0).hint.empty() && !pdk::faultOf(0x3FFF, 0).known);
}
// the fault memory of an EEPROM file: events instead of codes, little-endian freeze frames
static void storedFaults() {
    pdk::Bytes b(0x608, 0); auto slot = [&](int i, int ev, int ty, int no) { uint8_t *p = b.data() + 0x12 + 40 * i; p[0] = (uint8_t)ev; p[2] = (uint8_t)ty; p[9] = (uint8_t)no; return p + 12; };
    uint8_t *f = slot(0, 1, 7, 3); f[0] = 0x39; f[1] = 0x30; f = slot(2, 62, 15, 9); f[14] = 0x01; slot(3, 200, 1, 5);         // event 1 type 7 = P0962
    std::string j = pdk::storedFaults(b, "G070"), k = pdk::storedFaults(b, "G088"), u = pdk::storedFaults(b, "X123"); CHECK(balanced(j) && balanced(k) && balanced(u));
    CHECK(has(j, "\"known\":true") && has(j, "\"code\":\"P0962\"") && has(j, "\"name\":\"mileage at fault\",\"value\":\"123450\",\"unit\":\"km\""));
    CHECK(j.find("\"no\":9") < j.find("\"no\":5") && j.find("\"no\":5") < j.find("\"no\":3"));                                    // the newest first
    CHECK(has(j, "\"code\":\"U0129\"") != has(k, "\"code\":\"U0129\"") && has(k, "\"code\":\"U0418\""));                             // the one event the software versions name differently
    CHECK(has(j, "\"event\":200,\"type\":1,\"code\":\"\"")); CHECK(has(u, "\"known\":false") && !has(u, "\"code\":\"P"));
    CHECK(pdk::storedFaults({}, "G070") == "{\"known\":true,\"faults\":[]}" && pdk::storedFaults(pdk::Bytes(50, 1), "G070") == "{\"known\":true,\"faults\":[]}");
    b.assign(0x608, 0xFF); CHECK(balanced(pdk::storedFaults(b, "G070"))); for (int e = 1; e <= 162; e++) for (int t = 0; t < 16; t++) { b.assign(0x3A, 0xAA); b[0x12] = (uint8_t)e; b[0x13] = 0; b[0x14] = (uint8_t)t; b[0x15] = 0; CHECK(balanced(pdk::storedFaults(b, "G088"))); }
    for (const DtcEvent &e : DTC_EVENTS) CHECK(pdk::faultOf(e.code, 0).known);                                              // every code the table can give has a text
}
static void learnedData() {
    Rig r; std::string j = r.t.learned(); CHECK(balanced(j));
    CHECK(has(j, "\"rods_taught\":true") && has(j, "\"sw\":\"G088\"") && has(j, "\"market\":\"RW01\"") && has(j, "\"programmed\":\"12.03.2011\"") && has(j, "[0.05,9.12,2.05,-9.31,-2.11]"));
    CHECK(has(j, "\"hydraulics_learned\":false") && has(j, "\"need\":[\"Hydraulics\",\"Clutches\"]") && has(j, "123456 km") && has(j, "\"launch\":[3,3]"));
    Rig e; e.t.elm = true; std::string k = e.t.learned(); CHECK(has(k, "\"rods_taught\":true"));                          // smaller reads, same result
    for (auto &q : e.tcu.log) if (q[0] == 0x23 && q[2] < 0xD8) CHECK(q[4] <= 0x42);
    Rig u; for (int i = 0; i < 8; i++) u.tcu.mem[0xD962 + i] = 'X'; k = u.t.learned();                                     // another software layout: nothing decoded
    CHECK(has(k, "\"ok\":false") && has(k, "another software layout"));
    Rig w; w.tcu.rejectKey = true; CHECK(has(w.t.learned(), "refused the key")); CHECK(has(w.t.live(3), "not sent again") && w.tcu.keysSent == 1);   // one refusal, one key
    Rig x(1); CHECK(has(x.t.learned(), "Only for the Panamera 970") && x.tcu.log.empty());
    CHECK(!r.sent(0x34) && !r.sent(0x3D) && !r.sent(0x2E) && !r.sent(0x3B));                                             // never writes
}
static void liveData() {
    Rig r; const double mm[4] = {0.1, -12, 12, 9}; r.tcu.rods(mm); r.mark = 2; std::string j = r.t.live(5); CHECK(balanced(j));
    CHECK(has(j, "\"samples\":5") && has(j, "\"rod\":2,\"min_mm\":-12.00") && r.ev.size() == 5);
    std::string e = r.ev.back();
    CHECK(has(e, "\"mark\":2") && has(e, "\"valid\":true") && has(e, "\"rpm\":700") && has(e, "\"oil\":72") && has(e, "\"kl30\":13.80") && has(e, "\"supply\":[5.01,8.48]"));
    CHECK(has(e, "\"stat\":[0,0,0,0]")); const double far[4] = {0, -14, 0, 0}; r.tcu.rods(far); j = r.t.live(2); CHECK(has(j, "\"sensor_faults\":2"));
    CHECK(has(e, "\"eds\":[300,"));                                                                                     // measured currents 0 -> the driver's
    r.tcu.lag = 600; r.tcu.rods(mm); CHECK(has(r.t.live(2), "another memory layout"));                                            // complement broken: no wrong values shown
}
static void clutchTest() {
    Rig r; std::string j = r.t.clutches(6); CHECK(balanced(j) && has(j, "\"samples\":6") && has(j, "\"clutch\":2,\"min_bar\":5.") && !r.ev.empty() && has(r.ev[0], "\"mA\":[300,") && !has(r.ev[0], "shaft"));   // G088: shaft addresses unknown
    for (size_t i = 0; i < 4; i++) r.tcu.mem[0xD962 + i] = "G070"[i]; r.tcu.mem[0x73A6] = 0x58; r.tcu.mem[0x73A7] = 2; r.tcu.mem[0x73CE] = 0x2C; r.tcu.mem[0x73CF] = 1; r.ev.clear(); r.t.clutches(1); CHECK(has(r.ev[0], "\"shaft\":[600,300]"));
    Rig x(1); CHECK(has(x.t.clutches(2), "Only for the Panamera 970") && x.tcu.log.empty());
    int reads = 0; for (auto &m : r.tcu.log) if (m[0] == 0x23) reads++; CHECK(reads <= 2 + 6 * 3 + 4); CHECK(!r.sent(0x31) && !r.sent(0x34));
}
static void teachIn() {
    Rig r; std::string j = r.t.teachAll(); CHECK(balanced(j) && has(j, "{\"ok\":true"));
    std::vector<uint8_t> order; for (auto &q : r.tcu.log) if (q[0] == 0x31) order.push_back(q[1]); CHECK((order == std::vector<uint8_t>{0x20, 0x22, 0x21}));
    Rig c; c.tcu.oil = 41; j = c.t.teachAll(); CHECK(balanced(j) && has(j, "\"ok\":false") && has(j, "Gearbox oil temperature 60..110 C") && !has(j, "0xA00"));   // rods fine at 41, hydraulics not
    int clutch = 0; for (auto &q : c.tcu.log) if (q[0] == 0x31 && q[1] == 0x21) clutch++; CHECK(!clutch);
    Rig h; j = h.t.teach(TEACH_LID_CLUTCH); CHECK(has(j, "{\"ok\":false,\"text\":\"Hydraulic adaptation valid"));
    Rig s; s.tcu.teachPolls = 1000; s.t.onEvent = [&](const std::string &e) { if (has(e, "\"seconds\":3")) s.stop = true; }; j = s.t.teach(TEACH_LID_RODS); CHECK(has(j, "stopped") && s.sent(0x32) == 1);
    for (auto *q : {&r, &c, &h, &s}) for (auto &m : q->tcu.log) CHECK(!(m[0] == 0x31 && m[1] == 0x11));                    // the "wipe everything" routine is never sent
}
static void valves() {
    Rig r; CHECK(has(r.t.valve(2), "engine off")); r.tcu.rpm = 0; CHECK(has(r.t.valve(2), "\"valve\":\"EDS3\"") && has(r.t.valve(8), "\"valve\":\"MV2\"") && has(r.t.valve(10), "\"ok\":false"));
    int n = 0; for (auto &m : r.tcu.log) if (m[0] == 0x31 && m[1] == 0xD0) { n++; int bits = __builtin_popcount(m[2]) + __builtin_popcount(m[3]); CHECK(bits == 1); } CHECK(n == 3);
}
static void backups() {
    Rig r; r.tcu.flash.assign(0x178000, 0x55); r.tcu.dflash.assign(0x8000, 0xFF); std::string j = r.t.backup(1);
    CHECK(has(j, "Engine off") && !r.tcu.inFlasher);                                                                     // engine running: never entered
    r.tcu.rpm = 0; r.tcu.live(0); j = r.t.backup(1); CHECK(balanced(j) && has(j, "\"ignition_off\":true") && has(j, "\"kind\":\"flash\"") && r.tcu.inFlasher);
    Rig d; d.tcu.flash.assign(0x178000, 0x11); d.tcu.dflash.assign(0x8000, 0xFF); d.tcu.rpm = 0; d.tcu.live(0); j = d.t.backup(0); CHECK(balanced(j) && has(j, "\"block13\"") && has(j, "not a PDK 3000 dump"));
    Rig e; e.t.elm = true; CHECK(has(e.t.backup(0), "OpenPort") && e.tcu.log.empty());
    CHECK(!r.sent(0x34) && !d.sent(0x34) && !r.sent(0x31) && !d.sent(0x31));                                             // reads only, nothing erased or written
}
static void dumps(const char *folder) {
    DIR *dir = opendir(folder); if (!dir) return;
    while (dirent *f = readdir(dir)) { std::string n = f->d_name; if (n[0] == '.' || (!has(n, "EEprom") && !has(n, "IntFl") && !has(n, "eeprom"))) continue;
        std::ifstream in(std::string(folder) + "/" + n, std::ios::binary); pdk::Bytes b((std::istreambuf_iterator<char>(in)), {}); Rig r; std::string j = r.t.analyze(b, n); CHECK(balanced(j) && has(j, "\"ok\":true"));
        printf("--- %s (%zu bytes)\n%s", n.c_str(), b.size(), r.text.c_str()); }
    closedir(dir);
}
int main() {
    sk::Key k; k.fam = sk::FAM_KMUL; k.nb = 2; k.K = sim::DEMO_K2; k.A = sim::DEMO_A2; k.B = sim::DEMO_B2; sk::keys()["ASAM_seedkey_PDK"] = k;   // a made-up key
    diagnosis(); storedFaults(); learnedData(); liveData(); clutchTest(); teachIn(); valves(); backups();
    if (const char *d = getenv("PDK_DUMPS")) dumps(d);
    if (fails) { printf("%d FAILURE(S)\n", fails); return 1; }
    printf("ALL PDK TESTS PASSED\n"); return 0;
}
