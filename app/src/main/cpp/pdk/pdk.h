// PDK 3000 specialist functions (Porsche Panamera 970, TCU Continental 5WP54023 / TC1766), ported from PdkTool
// (github.com/brstic/pdk-3000-tool): decoded freeze frames, learned data, live shift-rod sensors, guided teach-in
// with every start condition, valve test, EEPROM / flash backup and its analysis.
// Portable: talks through pt::Bus, reports as JSON (for the screens and the AI) and as text lines (session log).
//
// 911 991 / Boxster, Cayman 981, 718 and 918 Spyder ("basic"): fault list and teach-in only; the functions that need
// the firmware's memory layout are for the 970's PDK 3000.
//
// Rules kept here: a key is sent once and never again after a refusal; memory is only read, never written; routine
// 0x11 (wipes every adaptation) is not offered; the flasher is entered only with the engine off and the car standing.
#pragma once
#include "../engine/bus.h"
#include "../engine/seedkey.h"

#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <ctime>
#include <functional>
#include <map>
#include <string>
#include <vector>

struct EnvSig { uint16_t id; uint8_t size; const char *name; double k; double off; const char *unit; };
#include "bits3063.h"
#include "clutch_decode.h"
#include "dtc_ff.h"
#include "dtc_table.h"
#include "eeprom_decode.h"
#include "env_signals.h"
#include "platforms.h"
#include "teachin_conditions.h"
#include "usage_decode.h"

namespace pdk {

using Bytes = std::vector<uint8_t>;

inline std::string js(const std::string &s) {
    std::string o = "\"";
    for (char c : s) switch (c) {
        case '"': o += "\\\""; break; case '\\': o += "\\\\"; break; case '\n': o += "\\n"; break; case '\r': break; case '\t': o += "\\t"; break;
        default: if ((unsigned char)c < 0x20) { char b[8]; snprintf(b, sizeof b, "\\u%04x", c); o += b; } else o += c; }
    return o + "\"";
}
inline std::string num(double v, int dec = 2) { if (!std::isfinite(v)) return "null"; char b[40]; snprintf(b, sizeof b, "%.*f", dec, v); return b; }
template <class T, class F> std::string arr(const T &v, F f) { std::string o = "["; bool first = true; for (auto &x : v) { if (!first) o += ","; first = false; o += f(x); } return o + "]"; }
inline std::string lines(const std::string &t) {
    std::vector<std::string> v; std::string cur;
    for (char c : t + "\n") { if (c != '\n') { cur += c; continue; } if (!cur.empty()) v.push_back(cur); cur.clear(); }
    return arr(v, [](const std::string &s) { size_t p = s.size() > 6 && s[0] == '[' && s[4] == ']' ? 6 : 0; return js(s.substr(p)); });
}
inline std::string hex(const Bytes &d) { std::string s; char b[4]; for (uint8_t x : d) { snprintf(b, sizeof b, "%02X ", x); s += b; } if (!s.empty()) s.pop_back(); return s; }
inline uint16_t le16(const uint8_t *p) { return (uint16_t)(p[0] | p[1] << 8); }
inline uint32_t crc32(const uint8_t *p, size_t n) {
    uint32_t c = 0xFFFFFFFFu;
    for (size_t i = 0; i < n; i++) { c ^= p[i]; for (int k = 0; k < 8; k++) c = (c >> 1) ^ (0xEDB88320u & (0u - (c & 1))); }
    return ~c;
}
// Porsche's calibration data sets for block 0x13, recognised by checksum (the data itself is not part of this app).
inline const char *mittenBin(const Bytes &blk) {
    if (blk.size() < 0x3E00) return nullptr;
    uint32_t c = crc32(blk.data(), 0x3E00);
    return c == 0x811C0A13 ? "970.618.970.00" : c == 0xF6C74A85 ? "970.618.971.00" : nullptr;
}

// ---- faults ---------------------------------------------------------------------------------------------------------
inline std::string pcode(uint16_t c) { char b[8]; snprintf(b, sizeof b, "%c%04X", "PCBU"[c >> 14], c & 0x3FFF); return b; }
inline std::string statusText(uint8_t st) {                 // ISO 14230-3: bit 7 warning lamp, bits 6..5 storage state
    static const char *S[] = {"no fault stored", "stored, not present now", "intermittent", "present now"};
    return std::string(S[(st >> 5) & 3]) + (st & 0x80 ? ", warning lamp" : "");
}
struct Fault { std::string text, hint; bool known = false; };
// The hints were written for PdkTool's buttons: name this app's pages instead.
inline std::string plainHint(std::string s) {
    static const char *R[][2] = {{" (0x20)", ""}, {" (0x21)", ""}, {" (0x22)", ""}, {"run TEACH-IN ", "teach "}, {"TEACH-IN", "teach-in"}, {"LIVE DATA", "Live data"}, {"READ FROM DONOR / Full backup", "Backup"},
        {"run Analyze EEPROM file", "open the file as a dump"}, {"[CLU] lines in EEPROM analysis show", "Learned data shows"}, {" ([CLU])", ""}, {"EEPROM analysis", "Learned data"},
        {"CHECK BLOCK 0x13 compares the BIN.", "Backup shows which data set block 0x13 holds."}, {"freeze-frame ID 3063 shows WHICH", "the freeze frame shows which"}, {" (freeze-frame IDs 13/14/15)", " or in the freeze frame"}};
    for (auto &r : R) for (size_t p; (p = s.find(r[0])) != std::string::npos;) s.replace(p, strlen(r[0]), r[1]);
    return s;
}
inline Fault faultOf(uint16_t code, int platform) {
    Fault f;
    if (platform == 0) {
        for (int i = 0; i < DTC_COUNT; i++) if (DTC_TABLE[i].code == code) { f.text = DTC_TABLE[i].en; f.hint = plainHint(DTC_TABLE[i].hint); f.known = true; break; }
    } else {
        const PlatDtc *t = platform == 1 ? DTC_9X1 : DTC_918; int n = platform == 1 ? PLAT_N(DTC_9X1) : PLAT_N(DTC_918);
        for (int i = 0; i < n; i++) if (t[i].code == code) { f.text = t[i].en; f.known = true; break; }
        if (code >= 0x1870 && code <= 0x1872) f.hint = "Run the teach-in: shift rods, then hydraulics, then clutches.";
    }
    return f;
}

// The 24 environment-data lists of the firmware (0xA0059210, 14 measurement IDs each).
static const uint16_t ENV_LISTS[24][14] = {
 {3,1,2,24,13,14,23,3,3,3,3,3,3,3}, {3,1,64,65,11,5,17,3,3,3,3,3,3,3}, {3,2,5,6,7,8,9,10,3,3,3,3,3,3}, {3,28,29,30,31,32,33,3,3,3,3,3,3,3},
 {3,9,34,35,36,37,40,42,3,3,3,3,3,3}, {3,15,13,14,17,6,12,3,3,3,3,3,3,3}, {3,17,2,1001,1002,1003,1004,3,3,3,3,3,3,3}, {3,24,2,46,22,10,17,3,3,3,3,3,3,3},
 {3,5,12,23,2,17,1,3,3,3,3,3,3,3}, {3,1,5,15,17,38,39,46,3,3,3,3,3,3}, {3,7,26,27,15,17,1,3,3,3,3,3,3,3}, {3,3001,3002,3003,3007,3009,3052,3054,3,3,3,3,3,3},
 {3,3063,3064,3068,3069,3070,3075,3,3,3,3,3,3,3}, {3,3034,3035,3073,3074,3049,3,3,3,3,3,3,3,3}, {3,3001,3003,3004,3005,3006,3007,3009,3019,3020,3051,3,3,3},
 {3,3001,3002,3007,3014,3020,3022,3024,3026,3050,3052,3053,3,3}, {3,3001,3002,3007,3013,3019,3021,3023,3025,3050,3052,3053,3,3},
 {3,3001,3004,3005,3007,3014,3020,3022,3026,3033,3043,3045,3056,3}, {3,3001,3004,3006,3007,3013,3019,3021,3025,3032,3042,3045,3056,3},
 {3,3001,3007,3014,3020,3022,3024,3026,3027,3029,3031,3033,3045,3}, {3,3001,3007,3013,3019,3021,3023,3025,3027,3028,3030,3032,3045,3},
 {3,3010,3011,3012,3052,3057,3058,3059,3060,3061,3062,3,3,3}, {3,3008,3017,3018,3054,3055,3057,3058,3059,3060,3065,3009,3,3}, {3,3008,3015,3016,3017,3018,3019,3020,3054,3057,3058,3059,3060,3},
};
inline const EnvSig *envSig(uint16_t id) { for (const EnvSig &e : ENV_SIGS) if (e.id == id) return &e; return nullptr; }
inline int envSize(uint16_t id) {
    if (const EnvSig *e = envSig(id)) return e->size;
    if (id > 1000) { if (id == 3002 || id == 3003 || id == 3012 || id == 3051) return 2; if (id == 3049 || id == 3073) return 3; return id == 3063 || id == 3074 ? 4 : 1; }
    static const uint16_t one[] = {1, 0xb, 0x16, 0x18, 0x19, 0x28, 0x2a, 0x2c, 0x2e, 0x33, 0x40, 0x41};
    for (uint16_t o : one) if (o == id) return 1;
    return 2;
}
struct Item { std::string name, value, unit; };
// "clutch 1 pressure (ssl_M_prs_clu_av)" -> "clutch 1 pressure": firmware and German names are for the notes, not the screen.
inline std::string plainName(std::string s) {
    size_t p = s.find(" ("); if (p == std::string::npos) return s;
    std::string in = s.substr(p); for (const char *w : {"_", "nibble", "getriebe", "Getriebe", "drehzahl", "geschwindigkeit", "Gang", "gang)", "..."}) if (in.find(w) != std::string::npos) return s.substr(0, p);
    return s;
}
// A 14-byte snapshot: the values of list k one after the other, big-endian (in the EEPROM itself little-endian); the list
// is padded with ID 3 (mileage).
inline std::vector<Item> snapshot(int k, const uint8_t *p, bool le = false) {
    std::vector<Item> v; int pos = 0, km = 0;
    for (int j = 0; j < 14 && pos < 14; j++) {
        uint16_t id = ENV_LISTS[k][j]; int sz = envSize(id);
        if (pos + sz > 14) break;
        if (id == 3 && km++) break;                                    // the padding after the last real value
        uint32_t raw = 0; for (int q = 0; q < sz; q++) raw = raw << 8 | p[pos + (le ? sz - 1 - q : q)];
        pos += sz;
        const EnvSig *s = envSig(id); char b[64]; const std::string nm = s ? plainName(s->name) : "", un = s ? (std::string(s->unit) == "C" ? "\xC2\xB0" "C" : s->unit) : "";
        if (!s) { snprintf(b, sizeof b, "%u", raw); v.push_back({"measurement " + std::to_string(id), b, "raw"}); continue; }
        if (id == 3063) {
            snprintf(b, sizeof b, "0x%08X", raw); v.push_back({nm, b, ""});
            for (int bt = 0; bt < 32; bt++) if ((raw >> bt & 1) && BITS3063[bt]) v.push_back({"lost: " + std::string(BITS3063[bt]), "", ""});
            continue;
        }
        if (sz > 2) { snprintf(b, sizeof b, "0x%0*X", sz * 2, raw); v.push_back({nm, b, ""}); continue; }
        if (id == 3008) { v.push_back({"gearbox oil temperature", std::to_string((int)(raw & 0xFC) - 40), "\xC2\xB0" "C"}); continue; }   // bits 0 and 1 are flags
        if (id == 3 && raw == 0xFFFF) { v.push_back({nm, "not recorded", ""}); continue; }
        double x = (sz == 2 && id != 3 ? (double)(int16_t)raw : (double)raw) * s->k + s->off;
        snprintf(b, sizeof b, "%.*f", s->k < 0.01 ? 3 : s->k < 1 ? 2 : 0, x); v.push_back({nm, b, un});
    }
    return v;
}

// ---- shift rods ----------------------------------------------------------------------------------------------------
struct Rods { double duty[4], last[4], pos[4], filt[4]; uint8_t stat[4]; bool ok; };
// 32 bytes at 0xD000271C (averaged duty, last sample, position, its complement), 8 at the filtered position, 4 status.
inline Rods decodeRods(const uint8_t *a, const uint8_t *filt, const uint8_t *stat) {
    Rods s; s.ok = true;
    for (int i = 0; i < 4; i++) {
        s.duty[i] = le16(a + 2 * i) * 100.0 / 32768; s.last[i] = le16(a + 8 + 2 * i) * 100.0 / 32768;
        // The complement is written a moment after the position, so on a running gearbox it may still belong to the sample
        // before (seen on a car, 2026-11-23: most samples a few counts apart). Within 0.1 mm that is the same position.
        int16_t p = (int16_t)le16(a + 16 + 2 * i); if (std::abs((int)p - (int)(int16_t)~le16(a + 24 + 2 * i)) > 26) s.ok = false;
        s.pos[i] = p / 256.0; s.filt[i] = filt ? (int16_t)le16(filt + 2 * i) / 256.0 : 0; s.stat[i] = stat ? stat[i] : 0;
    }
    return s;
}

struct Cond { int bit; std::string text; bool ok; };
inline std::vector<Cond> conditions(int platform, uint8_t lid, uint32_t word) {
    std::vector<Cond> v;
    auto add = [&](auto *t, int n) { for (int i = 0; i < n; i++) v.push_back({t[i].bit, t[i].text, (word >> t[i].bit & 1) != 0}); };
    if (platform == 0) {
        if (lid == TEACH_LID_RODS) add(TEACH_RODS, TEACH_COUNT(TEACH_RODS)); else if (lid == TEACH_LID_CLUTCH) add(TEACH_CLUTCH, TEACH_COUNT(TEACH_CLUTCH)); else add(TEACH_HYDR, TEACH_COUNT(TEACH_HYDR));
    } else if (platform == 1) {
        if (lid == TEACH_LID_RODS) add(COND_9X1_RODS, PLAT_N(COND_9X1_RODS)); else if (lid == TEACH_LID_CLUTCH) add(COND_9X1_CLUTCH, PLAT_N(COND_9X1_CLUTCH)); else add(COND_9X1_HYDR, PLAT_N(COND_9X1_HYDR));
    } else {
        if (lid == TEACH_LID_RODS) add(COND_918_RODS, PLAT_N(COND_918_RODS)); else if (lid == TEACH_LID_CLUTCH) add(COND_918_CLUTCH, PLAT_N(COND_918_CLUTCH)); else add(COND_918_HYDR, PLAT_N(COND_918_HYDR));
    }
    for (auto &c : v) { size_t p = c.text.find(" (cal 0x"); if (p == std::string::npos) p = c.text.find(", cal 0x"); if (p != std::string::npos) c.text = c.text.substr(0, p) + (c.text[p] == ',' ? ")" : ""); }   // without firmware addresses
    return v;
}

class Tool {
public:
    pt::Bus &b; int platform;                              // 0 = PDK 3000 (970), 1 = 991/981/718, 2 = 918
    std::function<void(const std::string &)> onText;        // report / session log lines
    std::function<void(const std::string &)> onEvent;       // JSON progress for the screen
    std::function<bool()> stopped = [] { return false; };
    bool *keyRejected = nullptr;                            // remembered for the whole connection
    std::atomic<int> *mark = nullptr;                       // MARK button of the live recording
    bool elm = false, fast = false;                         // ELM327: no long reads; fast: tests without waiting
    std::string dir, error;                                 // where files go; why the last call failed

    Tool(pt::Bus &bus, int plat) : b(bus), platform(plat) {}
    static bool haveKey() { return sk::find("ASAM_seedkey_PDK") != nullptr; }

    // ---- diagnosis ------------------------------------------------------------------------------------------------
    std::string diagnose() {
        std::string rp = "PDK_diag_" + stamp() + ".txt"; rep = "OWIS PDK diagnosis " + stamp() + "\r\n";
        session(0x81); wait(150);
        Bytes r; std::string ident;
        for (uint8_t id : {0x9B, 0x91, 0x92, 0x94}) if (x({0x1A, id}, r, 2000, true)) ident += (ident.empty() ? "" : " ") + ascii(r, 2);
        say("Ident: " + (ident.empty() ? "-" : ident));
        if (!x({0x18, 0x00, 0xFF, 0x00}, r, 3000)) { if (!b.gotAnswer) error = "The gearbox control unit does not answer."; return fail(); }
        std::vector<std::string> out; bool calib = false;
        for (size_t i = 2; i + 2 < r.size(); i += 3) {
            if (stopped()) break;
            uint16_t code = (uint16_t)(r[i] << 8 | r[i + 1]); uint8_t st = r[i + 2]; Fault f = faultOf(code, platform);
            if (code >= 0x186F && code <= 0x1872) calib = true;
            say(""); say("* " + pcode(code) + "  " + (f.known ? f.text : "(unknown code)") + "   [" + statusText(st) + "]"); if (!f.hint.empty()) say("    Check: " + f.hint);
            std::vector<std::string> frames; Bytes a;
            if (x({0x17, r[i], r[i + 1]}, a, 3000, true) && a.size() > 1) {
                int n = a[1];
                for (int k = 0; k < n && 2 + 24 * (k + 1) <= (int)a.size(); k++) {
                    const uint8_t *rec = a.data() + 2 + 24 * k; int ev = rec[4] << 8 | rec[5];
                    int list = ev >= 1 && ev <= (int)sizeof(EVT_LIST) ? EVT_LIST[ev - 1] : 255;
                    if (list > 23) { list = -1; for (int q = 0; q < DTC_FF_COUNT; q++) if (DTC_FF[q].code == code) { list = DTC_FF[q].list1; break; } }
                    std::vector<Item> items; if (platform == 0 && list >= 0 && list < 24) items = snapshot(list, rec + 10);
                    for (auto &it : items) say("      " + it.name + ": " + it.value + " " + it.unit);
                    frames.push_back("{\"count\":" + std::to_string(rec[3]) + ",\"event\":" + std::to_string(ev) + ",\"items\":" +
                        arr(items, [](const Item &t) { return "{\"name\":" + js(t.name) + ",\"value\":" + js(t.value) + ",\"unit\":" + js(t.unit) + "}"; }) +
                        ",\"raw\":" + js(hex(Bytes(rec, rec + 24))) + "}");
                }
            }
            out.push_back("{\"code\":" + js(pcode(code)) + ",\"text\":" + js(f.known ? f.text : "Unknown code") + ",\"hint\":" + js(f.hint) + ",\"status\":" + js(statusText(st)) +
                ",\"present\":" + ((st >> 5 & 3) == 3 ? "true" : "false") + ",\"frames\":" + arr(frames, [](const std::string &s) { return s; }) + "}");
            keepAlive();
        }
        say(""); say(out.empty() ? "No faults stored." : std::to_string(out.size()) + " fault(s). " + (calib ? "Calibration fault present: teach-in needed." : "No calibration fault (P186F-P1872)."));
        std::string path = save(rp, Bytes(rep.begin(), rep.end()));
        return "{\"ok\":true,\"ident\":" + js(ident) + ",\"calibration\":" + (calib ? "true" : "false") + ",\"file\":" + js(path) + ",\"faults\":" + arr(out, [](const std::string &s) { return s; }) + "}";
    }
    std::string clear() {
        session(0x89); wait(150); Bytes r;
        if (!x({0x14, 0xFF, 0x00}, r, 5000)) return fail();
        say("Gearbox fault memory cleared."); return "{\"ok\":true}";
    }

    // ---- learned data ----------------------------------------------------------------------------------------------
    // The EEPROM's mirror in RAM: read in the normal application, nothing in the control unit changes.
    std::string learned() {
        if (!ramSession()) return fail();
        Bytes id, b4, b5, p, q;
        if (!ident8(id)) return fail();
        for (uint32_t o = 0; o < 0xA00; o += ramChunk()) {
            uint8_t n = (uint8_t)std::min<uint32_t>(ramChunk(), 0xA00 - o);
            if (stopped()) { error = "Stopped."; return fail(); }
            if (!ram(0xD000C790 + o, n, p)) return fail();
            b4.insert(b4.end(), p.begin(), p.end()); event("{\"progress\":" + num((o + n) * 100.0 / 0xA00, 0) + ",\"what\":\"Reading learned data\"}");
        }
        for (uint32_t o = 0; o < 0x108; o += 0x42) if (ram(0xD000D190 + o, 0x42, p)) b5.insert(b5.end(), p.begin(), p.end()); else { b5.clear(); break; }
        session(0x81);
        Bytes all = b4; all.insert(all.end(), id.begin(), id.end()); std::string f = save("PDK_learned_" + stamp() + "_eeprom_ram.bin", all);
        return learnedJson("control unit", b4, id, b5, {}, {}, "", f);
    }
    // A dump from this app, PdkTool or a bench tool: EEPROM (32 / 128 KB), learned-data file, or the whole flash.
    std::string analyze(const Bytes &d, const std::string &name) {
        if (d.size() == 0xA00 + 0xA4) return learnedJson(name, Bytes(d.begin(), d.begin() + 0xA00), Bytes(d.begin() + 0xA00, d.end()), {}, {}, {}, "", "");
        if (d.size() >= 0x178000) return flashJson(d, name, "");
        pdkee::Parsed ps;
        if (!pdkee::parse(d.data(), d.size(), ps)) { error = "This is not a PDK 3000 dump: " + ps.error; return fail(); }
        auto pl = [&](int id, size_t skip) { Bytes v; auto it = ps.blocks.find(id); if (it != ps.blocks.end() && it->second.payload.size() > skip) v.assign(it->second.payload.begin() + skip, it->second.payload.end()); return v; };
        int bad = 0; std::string badl; for (auto &kv : ps.blocks) if (!kv.second.innerOk) { bad++; badl += " " + std::to_string(kv.first); }
        std::string blocks; pdkee::checkSubBlocks(ps, blocks);
        std::string crc = bad || ps.badRecords ? "Checksum problem in the EEPROM (blocks" + badl + "): the control unit may reset them." : "All checksums OK.";
        return learnedJson(name, pl(4, 6), pl(8, 2), pl(5, 6), pl(2, 2), pl(11, 2), crc + "\n" + blocks, "");
    }

    // ---- live data -------------------------------------------------------------------------------------------------
    // Until Stop (rounds 0) or a number of samples. Every sample goes to the CSV and to the screen.
    std::string live(int rounds) {
        if (!ramSession()) return fail();
        Bytes a, f, s, e, h, c1, c2, can, t;
        if (!ident8(t)) return fail();
        for (int k = 0; ; k++) {
            if (!ram(0xD000271C, 0x20, a)) return fail();
            if (decodeRods(a.data(), nullptr, nullptr).ok) break;
            if (k == 7) { error = "The sensor block fails its check: this control unit has another memory layout, so live data would be wrong."; return fail(); }
            wait(20);
        }
        const uint32_t fa = filteredAddr(a);
        std::string csv = "t_ms,mark,duty1_pct,duty2_pct,duty3_pct,duty4_pct,pos1_mm,pos2_mm,pos3_mm,pos4_mm,filt1_mm,filt2_mm,filt3_mm,filt4_mm,stat1,stat2,stat3,stat4,"
            "sample1_pct,sample2_pct,sample3_pct,sample4_pct,valid,press1_bar,press2_bar,press3_bar,supply1_V,supply2_V,kl30_V,hss1_V,hss2_V,hss3_V,hss4_V,"
            "eds1_mA,eds2_mA,eds3_mA,eds4_mA,eds5_mA,eds6_mA,eds7_mA,eds1_drv_mA,eds2_drv_mA,eds3_drv_mA,eds4_drv_mA,eds5_drv_mA,eds6_drv_mA,eds7_drv_mA,engine_rpm,vehicle_kmh,clutch_torque_raw,oil_temp_C\n";
        double mn[4], mx[4], dn[4], dx[4]; for (int i = 0; i < 4; i++) { mn[i] = dn[i] = 1e9; mx[i] = dx[i] = -1e9; }
        int n = 0, miss = 0, faults = 0; uint32_t t0 = pt::nowMs(), tp = t0;
        while (!stopped() && (rounds <= 0 || n < rounds)) {
            bool ok = ram(0xD000271C, 0x20, a, true) && ram(fa, 8, f, true) && ram(0xD0003212, 4, s, true);
            if (!ok) { if (++miss > 20) { error = "The control unit stopped answering."; break; } wait(100); continue; }
            miss = 0;
            bool ex = ram(0xD0002760, 0x20, e, true) && ram(0xD0002790, 0x42, h, true);
            bool dr = ex && ram(0xD0001698, 0xFC, c1, true) && ram(0xD00017B0, 0x3A, c2, true);
            bool cn = ram(0xD0003DC8, 0x18, can, true); bool oil = ram(0xD000290E, 1, t, true) && !t.empty() && t[0] < 200;
            Rods r = decodeRods(a.data(), f.data(), s.data()); int mk = mark ? mark->load() : 0; uint32_t now = pt::nowMs();
            double press[3] = {}, sup[2] = {}, kl = 0, hss[4] = {}, eds[7] = {}, drv[7] = {}; int rpm = -1, tq = 0; double kmh = -1;
            if (ex) {
                for (int i = 0; i < 7; i++) eds[i] = le16(&e[2 * i]) / 10.0; for (int i = 0; i < 3; i++) press[i] = (int16_t)le16(&e[0x1A + 2 * i]) / 1000.0;
                for (int i = 0; i < 2; i++) sup[i] = (int16_t)le16(&h[2 + 2 * i]) / 1000.0; for (int i = 0; i < 4; i++) hss[i] = le16(&h[0x30 + 2 * i]) / 1000.0; kl = le16(&h[0x40]) / 1000.0;
            }
            if (dr) for (int i = 0; i < 7; i++) drv[i] = le16(i < 5 ? &c1[0x38 * i] : &c2[0x38 * (i - 5)]) / 10.0;
            // On a car the measured currents read 0 although the valves were driven (2026-11-23): show the driver's value then.
            bool noMeas = true; for (double v : eds) if (v > 0) noMeas = false; const double *shown = noMeas && dr ? drv : eds;
            if (cn) { tq = (int16_t)le16(&can[2]); rpm = le16(&can[6]) / 4; kmh = le16(&can[0x16]) * 0.01; }
            bool sf = ((r.stat[0] | r.stat[1] | r.stat[2] | r.stat[3]) & 8) != 0; if (sf) faults++;
            char m[700]; int o = snprintf(m, sizeof m, "%u,%d", now - t0, mk); auto put = [&](const char *fm, double v) { o += snprintf(m + o, sizeof m - o, fm, v); };
            for (double v : r.duty) put(",%.2f", v); for (double v : r.pos) put(",%.3f", v); for (double v : r.filt) put(",%.3f", v); for (int v : r.stat) put(",%.0f", v); for (double v : r.last) put(",%.2f", v);
            put(",%.0f", r.ok); for (double v : press) put(",%.3f", v); for (double v : sup) put(",%.3f", v); put(",%.3f", kl); for (double v : hss) put(",%.3f", v); for (double v : eds) put(",%.1f", v);
            for (double v : drv) put(",%.1f", v); put(",%.0f", rpm); put(",%.2f", kmh); put(",%.0f", tq); if (oil) put(",%.0f", t[0] - 40.0); else o += snprintf(m + o, sizeof m - o, ",");
            csv += std::string(m) + "\n";
            if (r.ok) for (int i = 0; i < 4; i++) { mn[i] = std::min(mn[i], r.pos[i]); mx[i] = std::max(mx[i], r.pos[i]); dn[i] = std::min(dn[i], r.duty[i]); dx[i] = std::max(dx[i], r.duty[i]); }
            auto four = [](const double *v, int k, int d) { std::string z = "["; for (int i = 0; i < k; i++) z += (i ? "," : "") + num(v[i], d); return z + "]"; };
            event("{\"live\":{\"t\":" + std::to_string(now - t0) + ",\"mark\":" + std::to_string(mk) + ",\"valid\":" + (r.ok ? "true" : "false") + ",\"duty\":" + four(r.duty, 4, 1) + ",\"pos\":" + four(r.pos, 4, 2) +
                ",\"stat\":[" + std::to_string(r.stat[0]) + "," + std::to_string(r.stat[1]) + "," + std::to_string(r.stat[2]) + "," + std::to_string(r.stat[3]) + "]" +
                (ex ? ",\"press\":" + four(press, 3, 2) + ",\"supply\":" + four(sup, 2, 2) + ",\"kl30\":" + num(kl) + ",\"hss\":" + four(hss, 4, 2) + ",\"eds\":" + four(shown, 7, 0) : "") +
                (cn ? ",\"rpm\":" + std::to_string(rpm) + ",\"kmh\":" + num(kmh, 1) + ",\"torque\":" + std::to_string(tq) : "") + (oil ? ",\"oil\":" + std::to_string(t[0] - 40) : "") + "}}");
            n++; if (now - tp > 1000) { keepAlive(); tp = now; } wait(rounds > 0 ? 100 : 40);
        }
        session(0x81);
        std::string path = n ? save("PDK_rods_" + stamp() + ".csv", Bytes(csv.begin(), csv.end())) : "";
        if (!n) { if (error.empty()) error = "No samples were read."; return fail(); }
        std::string rg = "["; for (int i = 0; i < 4; i++) { rg += std::string(i ? "," : "") + "{\"rod\":" + std::to_string(i + 1) + ",\"min_mm\":" + num(mn[i]) + ",\"max_mm\":" + num(mx[i]) + ",\"min_duty\":" + num(dn[i], 1) + ",\"max_duty\":" + num(dx[i], 1) + "}";
            say("Rod " + std::to_string(i + 1) + ": " + num(mn[i]) + " .. " + num(mx[i]) + " mm, duty " + num(dn[i], 1) + " .. " + num(dx[i], 1) + " %"); }
        return "{\"ok\":true,\"samples\":" + std::to_string(n) + ",\"sensor_faults\":" + std::to_string(faults) + ",\"ranges\":" + rg + "],\"file\":" + js(path) + ",\"note\":" + js(error) + "}";
    }

    // Clutches only: few reads, so several times faster than live(). For "how fast does the pressure follow": engine
    // idling, foot on the brake, N -> D a few times. Input shaft speeds only on SW G070, whose addresses are known.
    std::string clutches(int rounds) {
        Bytes id, a, c, k, s; if (!ramSession() || !ident8(id)) return fail();
        const bool shafts = str(id, 0xD000D962, 4) == "G070"; std::string csv = "t_ms,mark,k1_bar,k2_bar,p3_bar,eds1_mA,eds2_mA,engine_rpm,n1_rpm,n2_rpm,vehicle_kmh,torque_raw\n";
        int n = 0, miss = 0; uint32_t t0 = pt::nowMs(), tp = t0, te = 0; double pmin[2] = {1e9, 1e9}, pmax[2] = {-1e9, -1e9}, imin[2] = {1e9, 1e9}, imax[2] = {-1e9, -1e9}, atMax[2] = {0, 0};
        while (!stopped() && (rounds <= 0 || n < rounds)) {
            if (!ram(0xD0002760, 0x20, a, true) || !ram(0xD0001698, 0x3A, c, true) || !ram(0xD0003DC8, 0x18, k, true)) { if (++miss > 20) { error = "The control unit stopped answering."; break; } wait(50); continue; }
            miss = 0; bool sh = shafts && ram(0xD00073A6, 0x2A, s, true); uint32_t now = pt::nowMs(); double p[3], i2[2] = {le16(&c[0]) / 10.0, le16(&c[0x38]) / 10.0};
            for (int j = 0; j < 3; j++) p[j] = (int16_t)le16(&a[0x1A + 2 * j]) / 1000.0;
            int rpm = le16(&k[6]) / 4, tq = (int16_t)le16(&k[2]), n1 = sh ? le16(&s[0]) : -1, n2 = sh ? le16(&s[0x28]) : -1, mk = mark ? mark->load() : 0; double kmh = le16(&k[0x16]) * 0.01;
            for (int j = 0; j < 2; j++) { pmin[j] = std::min(pmin[j], p[j]); if (p[j] > pmax[j]) { pmax[j] = p[j]; atMax[j] = i2[j]; } imin[j] = std::min(imin[j], i2[j]); imax[j] = std::max(imax[j], i2[j]); }
            char m[200]; snprintf(m, sizeof m, "%u,%d,%.3f,%.3f,%.3f,%.1f,%.1f,%d,%d,%d,%.2f,%d\n", now - t0, mk, p[0], p[1], p[2], i2[0], i2[1], rpm, n1, n2, kmh, tq); csv += m; n++;
            if (n == 1 || now - te > 90) { te = now; event("{\"clutch\":{\"t\":" + std::to_string(now - t0) + ",\"mark\":" + std::to_string(mk) + ",\"bar\":[" + num(p[0]) + "," + num(p[1]) + "],\"mA\":[" + num(i2[0], 0) + "," + num(i2[1], 0) + "],\"rpm\":" + std::to_string(rpm) +
                (sh ? ",\"shaft\":[" + std::to_string(n1) + "," + std::to_string(n2) + "]" : "") + "}}"); }
            if (now - tp > 1000) { keepAlive(); tp = now; }
        }
        session(0x81); if (!n) { if (error.empty()) error = "No samples were read."; return fail(); }
        double sec = (pt::nowMs() - t0) / 1000.0; std::string path = save("PDK_clutch_" + stamp() + ".csv", Bytes(csv.begin(), csv.end())), v = "[";
        for (int j = 0; j < 2; j++) { v += std::string(j ? "," : "") + "{\"clutch\":" + std::to_string(j + 1) + ",\"min_bar\":" + num(pmin[j]) + ",\"max_bar\":" + num(pmax[j]) + ",\"mA_at_max\":" + num(atMax[j], 0) + ",\"min_mA\":" + num(imin[j], 0) + ",\"max_mA\":" + num(imax[j], 0) + "}";
            say("Clutch " + std::to_string(j + 1) + ": " + num(pmin[j]) + " .. " + num(pmax[j]) + " bar (" + num(atMax[j], 0) + " mA at the highest pressure)"); }
        return "{\"ok\":true,\"samples\":" + std::to_string(n) + ",\"per_second\":" + num(sec > 0 ? n / sec : 0, 1) + ",\"clutches\":" + v + "],\"file\":" + js(path) + ",\"note\":" + js(error) + "}";
    }

    // ---- teach-in --------------------------------------------------------------------------------------------------
    static const char *teachName(uint8_t lid) { return lid == TEACH_LID_RODS ? "Shift rods" : lid == TEACH_LID_CLUTCH ? "Clutches" : "Hydraulics"; }
    std::string teach(uint8_t lid) { bool ok = false; std::string s = teachOne(lid, ok); return "{\"ok\":" + std::string(ok ? "true" : "false") + (ok ? "" : ",\"error\":" + js(error)) + ",\"steps\":[" + s + "]}"; }
    // The order the firmware needs: the clutch teach-in is refused without a valid hydraulic adaptation.
    std::string teachAll() {
        std::string s; bool ok = true;
        for (uint8_t lid : {TEACH_LID_RODS, TEACH_LID_HYDR, TEACH_LID_CLUTCH}) { s += (s.empty() ? "" : ",") + teachOne(lid, ok); if (!ok) break; }
        return "{\"ok\":" + std::string(ok ? "true" : "false") + (ok ? "" : ",\"error\":" + js(error)) + ",\"steps\":[" + s + "]}";
    }

    // ---- valve test ------------------------------------------------------------------------------------------------
    static const char *valveName(int v) { static const char *N[] = {"EDS1", "EDS2", "EDS3", "EDS4", "EDS5", "EDS6", "EDS7", "MV1", "MV2", "MV3"}; return v >= 0 && v < 10 ? N[v] : nullptr; }
    std::string valve(int v) {
        if (!valveName(v)) { error = "No such valve."; return fail(); }
        if (platform != 0) return only970();
        uint8_t b0 = v < 7 ? 1 << v : 0, b1 = v < 7 ? 0 : 1 << (v - 7); Bytes r;
        say(std::string("Valve test ") + valveName(v));
        if (!start({0x31, 0xD0, b0, b1})) { if (b.lastNrc == 0x22) error = "Refused: ignition on, engine off, selector in P."; return fail(); }
        int st = 1;
        for (int t = 0; t < 60 && !stopped(); t++) { wait(500); keepAlive(); if (x({0x33, 0xD0}, r, 3000, true) && r.size() >= 3) { st = r[2]; event("{\"valve\":" + js(valveName(v)) + ",\"status\":" + js(teachStatusText(r[2])) + "}"); if (st != 1) break; } }
        x({0x32, 0xD0}, r, 3000, true); session(0x81);
        say(std::string(valveName(v)) + ": " + teachStatusText((unsigned char)st));
        return "{\"ok\":" + std::string(st == 2 || st == 1 ? "true" : "false") + ",\"valve\":" + js(valveName(v)) + ",\"status\":" + js(st == 1 ? "stopped" : teachStatusText((unsigned char)st)) + "}";
    }

    // ---- backups (read-only, through the control unit's flasher) -----------------------------------------------------
    // what: 0 = calibration block 0x13 + EEPROM, 1 = the whole flash + EEPROM
    std::string backup(int what) {
        if (platform != 0) return only970();
        if (elm) { error = "The backup needs an OpenPort 2.0: an ELM327 is too slow and cuts long answers."; return fail(); }
        std::string pre = "PDK_" + std::string(what ? "full_" : "donor_") + stamp();
        std::string first; if (!what) { first = learned(); if (stopped()) { error = "Stopped."; return fail(); } }
        if (!flasher()) return fail();
        Bytes img, p; std::string parts, warn;
        if (what) {
            const uint8_t L = 0x40;
            for (uint32_t a = 0; a < 0x178000; a += L) {
                if (stopped()) { error = "Stopped."; return flasherFail(); }
                if (!flash(a, L, p)) return flasherFail();
                img.insert(img.end(), p.begin(), p.end());
                if (!(a & 0xFFF)) event("{\"progress\":" + num(a * 97.0 / 0x178000, 1) + ",\"what\":\"Reading the flash\"}");
            }
            parts = flashJson(img, "control unit", save(pre + "_IntFl.bin", img));
        } else {
            Bytes blk, r;
            if (x({0x35, 0x01, 0xC0, 0x00, 0x00, 0x00, 0x3E, 0x00}, r, 5000)) {
                while (blk.size() < 0x3E00 && !stopped() && x({0x36}, r, 3000, true) && r.size() > 1) blk.insert(blk.end(), r.begin() + 1, r.end());
                x({0x37}, r, 5000, true);
            }
            if (blk.size() >= 0x3E00) { blk.resize(0x3E00); const char *mb = mittenBin(blk);
                parts = "{\"ok\":true,\"block13\":" + js(mb ? std::string("Porsche data set ") + mb : "not a known Porsche data set") + ",\"file\":" + js(save(pre + "_block13.bin", blk)) + "}"; }
            else warn = "The calibration block 0x13 could not be read. ";
        }
        Bytes ee; bool ok = true;
        for (uint32_t s : {0xE00000u, 0xE10000u}) for (uint32_t o = 0; o < 0x4000 && ok; o += 0x40) {
            if (stopped() || !flash(s + o, 0x40, p)) { ok = false; break; }
            ee.insert(ee.end(), p.begin(), p.end()); if (!(o & 0x7FF)) event("{\"progress\":" + num(what ? 97 + ee.size() * 3.0 / 0x8000 : ee.size() * 100.0 / 0x8000, 0) + ",\"what\":\"Reading the EEPROM\"}");
        }
        std::string le;
        if (ok) { std::string f = save(pre + "_EEprom.bin", ee); le = analyze(ee, "control unit"); parts += (parts.empty() ? "" : ",") + std::string("{\"ok\":true,\"file\":") + js(f) + "}"; }
        else warn += "The EEPROM image could not be read.";
        say(IGN_OFF);
        return "{\"ok\":" + std::string(parts.empty() ? "false" : "true") + ",\"ignition_off\":true,\"note\":" + js(IGN_OFF) + ",\"warning\":" + js(warn) + ",\"parts\":[" + parts + "],\"learned\":" + (le.empty() ? first.empty() ? "null" : first : le) + "}";
    }

    static constexpr const char *IGN_OFF = "The gearbox control unit is still in its programming mode. Switch the ignition OFF for 10 seconds before you do anything else.";
    static std::string stamp() { time_t t = time(nullptr); char s[32]; strftime(s, sizeof s, "%Y%m%d_%H%M%S", localtime(&t)); return s; }

private:
    std::string rep; bool ramOpen = false;
    void say(const std::string &s) { rep += s + "\r\n"; if (onText && !s.empty()) onText(s); }
    void event(const std::string &j) { if (onEvent) onEvent(j); }
    void wait(unsigned ms) { if (!fast) pt::sleepMs(ms); }
    std::string fail() { if (error.empty()) error = "The control unit refused."; say("[PDK] " + error); return "{\"ok\":false,\"error\":" + js(error) + "}"; }
    std::string flasherFail() { std::string e = error; say(IGN_OFF); return "{\"ok\":false,\"ignition_off\":true,\"error\":" + js(e) + ",\"note\":" + js(IGN_OFF) + "}"; }
    std::string only970() { error = "Only for the Panamera 970's PDK 3000: the memory layout of this control unit is not known."; return fail(); }
    static std::string ascii(const Bytes &r, size_t from) { std::string s; for (size_t i = from; i < r.size(); i++) if (r[i] >= 0x20 && r[i] < 0x7F) s += (char)r[i]; while (!s.empty() && s.back() == ' ') s.pop_back(); return s; }

    bool x(const Bytes &rq, Bytes &r, unsigned tmo, bool quiet = false) {
        if (b.xfer(rq, r, tmo)) return true;
        if (!quiet) error = b.lastNrc ? "The control unit refused: " + pt::nrcText(b.lastNrc) + "." : "No answer from the gearbox control unit.";
        return false;
    }
    bool session(uint8_t s) { Bytes r; ramOpen = false; return x({0x10, s}, r, 3000, true); }
    void keepAlive() { Bytes r; b.xfer({0x3E, 0x01}, r, 300); }
    bool unlock() {
        const sk::Key *k = sk::find("ASAM_seedkey_PDK");
        if (!k) { error = "This needs owis.keys (the key file built from your PIWIS). Import it first."; return false; }
        if (keyRejected && *keyRejected) { error = "The control unit refused the key on this connection. It is not sent again."; return false; }
        Bytes r;
        if (!x({0x27, 0x01}, r, 2000)) return false;
        if (r.size() < 4) { error = "Unexpected answer to the security request."; return false; }
        Bytes seed(r.begin() + 2, r.begin() + 4), key;
        if (!seed[0] && !seed[1]) return true;                                       // already unlocked
        if (!sk::compute(*k, seed, key) || key.size() != 2) { error = "The key could not be computed."; return false; }
        if (x({0x27, 0x02, key[0], key[1]}, r, 2000)) return true;
        if (b.gotAnswer && keyRejected) *keyRejected = true;
        error = b.gotAnswer ? "The control unit refused the key (" + pt::nrcText(b.lastNrc) + "). It is not sent again." : "No answer to the key.";
        return false;
    }
    // ReadMemoryByAddress of the application: RAM only, session 0x86 after the unlock (10 89 -> 27 -> 10 86).
    bool ramSession() {
        if (platform != 0) { only970(); return false; }
        session(0x89); wait(150);
        if (!unlock()) return false;
        Bytes r; if (!x({0x10, 0x86}, r, 3000)) return false;
        wait(100); ramOpen = true; return true;
    }
    unsigned ramChunk() const { return elm ? 0x40 : 0xF0; }
    bool ram(uint32_t a, uint8_t len, Bytes &out, bool quiet = false) {
        // One request must stay inside one memory type (1 up to 0xD18B, 2 above), else NRC 0x31 (seen on a car, 2026-12-26).
        if (a <= 0xD000D18Bu && a + len > 0xD000D18Cu) {
            Bytes p, q; uint8_t n = (uint8_t)(0xD000D18Cu - a);
            if (!ram(a, n, p, quiet) || !ram(0xD000D18Cu, len - n, q, quiet)) return false;
            p.insert(p.end(), q.begin(), q.end()); out = p; return true;
        }
        uint32_t o = a - 0xD0000000u; Bytes r;
        if (!x({0x23, (uint8_t)(a <= 0xD000D18Bu ? 1 : 2), (uint8_t)(o >> 8), (uint8_t)o, len}, r, 1500, quiet)) return false;
        if (r.size() < 1u + len) { error = "The answer was cut short. Use an OpenPort 2.0 for this."; return false; }
        out.assign(r.begin() + 1, r.begin() + 1 + len); return true;
    }
    // Block 8 (identification) also proves that this is the memory layout we know, before anything else is decoded.
    bool ident8(Bytes &id) {
        if (!ram(0xD000D91C, 0xA4, id)) return false;
        std::string sw = str(id, 0xD000D962, 8), pn = str(id, 0xD000D9A6, 11);
        if (sw.size() >= 4 && sw[0] == 'G' && isdigit((unsigned char)sw[1]) && pn.rfind("970", 0) == 0) return true;
        error = "This control unit has another software layout (" + sw + " / " + pn + "). Its memory is not decoded, to avoid wrong values."; return false;
    }
    static std::string str(const Bytes &id, uint32_t ramAddr, int len) {
        std::string s; size_t o = ramAddr - 0xD000D91Cu; for (int i = 0; i < len && o + i < id.size(); i++) { char c = (char)id[o + i]; s += c >= 32 && c < 127 ? c : '.'; }
        while (!s.empty() && (s.back() == ' ' || s.back() == '.')) s.pop_back(); return s;
    }
    // Filtered positions sit elsewhere in SW G088 than in G070: the right place follows the raw positions.
    uint32_t filteredAddr(const Bytes &a) {
        uint32_t best = 0xD0009758; double err = 1e9; Bytes c;
        for (uint32_t t : {0xD0009758u, 0xD000980Cu}) if (ram(t, 8, c, true)) {
            double e = 0; for (int i = 0; i < 4; i++) e += std::fabs(((int16_t)le16(&c[2 * i]) - (int16_t)le16(&a[16 + 2 * i])) / 256.0); if (e < err) { err = e; best = t; } }
        return best;
    }

    bool start(const Bytes &rq) {                                                      // routines run in 0x89, some units want 0x86
        Bytes r;
        session(0x89); wait(150); if (x(rq, r, 5000)) return true;
        if (b.lastNrc == 0x22 || !b.gotAnswer || stopped()) return false;
        return platform == 0 && ramSession() && x(rq, r, 5000);
    }
    std::string condJson(uint8_t lid, const Bytes &r, int &bad) {
        bad = 0; if (r.size() < 7) return "[]";
        uint32_t w = (uint32_t)r[3] << 24 | r[4] << 16 | r[5] << 8 | r[6]; auto v = conditions(platform, lid, w);
        for (auto &c : v) { if (!c.ok) bad++; say(std::string("   [") + (c.ok ? "OK" : "!!") + "] " + c.text); }
        return arr(v, [](const Cond &c) { return "{\"ok\":" + std::string(c.ok ? "true" : "false") + ",\"text\":" + js(c.text) + "}"; });
    }
    std::string teachOne(uint8_t lid, bool &ok) {
        std::string nm = teachName(lid); Bytes r; ok = false; int bad = 0; error.clear();
        auto res = [&](const std::string &st, const std::string &conds) { return "{\"name\":" + js(nm) + ",\"ok\":" + (ok ? "true" : "false") + ",\"status\":" + js(st) + ",\"conditions\":" + (conds.empty() ? "[]" : conds) + "}"; };
        say("Teach-in: " + nm); event("{\"teach\":" + js(nm) + ",\"status\":\"starting\",\"seconds\":0}");
        if (!start({0x31, lid})) {
            if (b.lastNrc != 0x22) { fail(); return res("not started", ""); }
            say(nm + ": start conditions not met"); std::string c; if (x({0x33, lid}, r, 3000, true)) c = condJson(lid, r, bad);
            error = nm + ": " + std::to_string(bad) + " start condition(s) not met."; return res("start conditions not met", c);
        }
        int st = 1; uint32_t last = 0xFFFFFFFF; int silent = 0;
        for (int t = 1; t <= 600 && !stopped(); t++) {
            wait(1000); keepAlive();
            if (!x({0x33, lid}, r, 3000, true) || r.size() < 3) { if (++silent > 15) { error = "The control unit stopped answering during the teach-in."; st = 7; break; } continue; }
            silent = 0; st = r[2]; uint32_t steps = r.size() >= 11 ? (uint32_t)r[7] << 24 | r[8] << 16 | r[9] << 8 | r[10] : 0; std::string val;
            if (r.size() >= 20) { int v[4]; for (int i = 0; i < 4; i++) v[i] = (int16_t)(r[12 + 2 * i] << 8 | r[13 + 2 * i]); char m[120];
                if (lid == TEACH_LID_RODS) snprintf(m, sizeof m, "rods %+.2f %+.2f %+.2f %+.2f mm", v[0] / 256.0, v[1] / 256.0, v[2] / 256.0, v[3] / 256.0);
                else if (lid == TEACH_LID_CLUTCH) snprintf(m, sizeof m, "input shafts %d / %d rpm, pressure %d / %d", v[0], v[1], v[2], v[3]); else snprintf(m, sizeof m, "regulator currents %d %d %d %d", v[0], v[1], v[2], v[3]); val = m; }
            if (steps != last || t % 10 == 0) { say("  " + std::to_string(t) + " s  " + teachStatusText((unsigned char)st) + "  " + val); last = steps; }
            event("{\"teach\":" + js(nm) + ",\"status\":" + js(teachStatusText((unsigned char)st)) + ",\"seconds\":" + std::to_string(t) + ",\"values\":" + js(val) + "}");
            if (st != 1) break;
        }
        if (stopped() || st == 1) { Bytes q; x({0x32, lid}, q, 3000, true); session(0x81); error = nm + (stopped() ? ": stopped." : ": not finished after 10 minutes, stopped."); say(error); return res("stopped", ""); }
        ok = st == 2; std::string c; if (!ok) { c = condJson(lid, r, bad); if (error.empty()) error = nm + ": " + teachStatusText((unsigned char)st) + "."; } else error.clear();
        say(nm + (ok ? ": finished OK" : ": FAILED")); return res(ok ? "finished" : teachStatusText((unsigned char)st), c);
    }

    // The flasher (10 85). Only with the engine off and the car standing; asked of the control unit itself first.
    bool flasher() {
        Bytes c, r; if (!ramSession() || !ident8(c) || !ram(0xD0003DC8, 0x18, c)) return false;
        int rpm = le16(&c[6]) / 4; double kmh = le16(&c[0x16]) * 0.01;
        if ((rpm > 50 && rpm < 16000) || (kmh > 1 && kmh < 600)) { error = "Engine off and car standing first (ignition on)."; return false; }
        session(0x89); wait(150); if (!unlock()) return false;
        if (!x({0x10, 0x85}, r, 3000)) { error += " Car standing, engine off, ignition on."; return false; }
        wait(800); say("The gearbox control unit is in its programming mode (reading only)."); return true;
    }
    bool flash(uint32_t a, uint8_t len, Bytes &out) {
        Bytes r, rq = {0x23, (uint8_t)(a >> 16), (uint8_t)(a >> 8), (uint8_t)a, len};
        if (!x(rq, r, 2000)) { if (b.lastNrc != 0x33 || !unlock() || !x(rq, r, 2000)) return false; }     // the flasher asks for its own unlock
        if (r.size() < 1u + len) { error = "The answer was cut short."; return false; }
        out.assign(r.begin() + 1, r.begin() + 1 + len); return true;
    }
    std::string flashJson(const Bytes &d, const std::string &src, const std::string &file) {
        auto has = [&](const char *t) { return std::search(d.begin(), d.end(), t, t + strlen(t)) != d.end(); };
        std::string sw = has("ZGXD8800") ? "G088" : has("ZGXD7000") ? "G070" : "unknown"; const char *mb = mittenBin(Bytes(d.begin() + 0x1C000, d.begin() + 0x1FE00));
        say("Flash: software " + sw + ", block 0x13 " + (mb ? mb : "not a known Porsche data set"));
        return "{\"ok\":true,\"kind\":\"flash\",\"source\":" + js(src) + ",\"sw\":" + js(sw) + ",\"block13\":" + js(mb ? std::string("Porsche data set ") + mb : "not a known Porsche data set") + ",\"file\":" + js(file) + "}";
    }
    std::string learnedJson(const std::string &src, const Bytes &b4, const Bytes &id, const Bytes &b5, const Bytes &b2, const Bytes &b11, const std::string &checks, const std::string &file) {
        if (b4.size() < 0x7B0) { error = "The adaptation block is missing."; return fail(); }
        auto s16 = [&](int o) { return (int16_t)le16(&b4[o]); }; auto u32 = [&](int o) { return (uint32_t)le16(&b4[o]) | (uint32_t)le16(&b4[o + 2]) << 16; };
        bool rods = le16(&b4[0x238]) == 0xA55A, hyd = (u32(pdkclu::O_HYDST) & 0x60000000u) == 0x20000000u, clu = true;
        for (int k = 0; k < 2; k++) clu = clu && ((uint16_t)s16(k ? pdkclu::O_FLG2 : pdkclu::O_FLG1) & 0x0101) == 0x0101 && s16(k ? pdkclu::O_TP2 : pdkclu::O_TP1) != -1;
        std::vector<std::string> need; if (!rods) need.push_back("Shift rods"); if (!hyd) need.push_back("Hydraulics"); if (!clu || !hyd) need.push_back("Clutches");
        std::string v = "["; for (int r = 0; r < 4; r++) { v += r ? ",[" : "["; for (int k = 0; k < 5; k++) v += (k ? "," : "") + num(s16(0x208 + 12 * r + 2 * k) / 256.0); v += "]"; } v += "]";
        std::string cl = pdkclu::clutchReport(b4), us = b5.size() >= 0x108 ? pdkuse::usageReport(b5, b2, {}, b11) : "";
        std::string prog; if (id.size() >= 0x81) { size_t o = 0xD000D99A - 0xD000D91C; char d[24]; snprintf(d, sizeof d, "%02x.%02x.20%02x", id[o], id[o + 1], id[o + 2]); if (isdigit((unsigned char)d[0]) && isdigit((unsigned char)d[3])) prog = d; }
        std::string sum = need.empty() ? "Everything is learned: shift rods, hydraulics and clutches." : "Teach-in needed: " + [&] { std::string z; for (auto &n : need) z += (z.empty() ? "" : ", ") + n; return z; }() + ".";
        say("Learned data (" + src + "): SW " + str(id, 0xD000D962, 8) + ", market " + str(id, 0xD000D976, 4) + ". " + sum);
        std::string t = cl + us; std::string cur; for (char c : t) { if (c == '\n') { say("  " + cur); cur.clear(); } else cur += c; }
        return "{\"ok\":true,\"kind\":\"learned\",\"source\":" + js(src) + ",\"vin\":" + js(str(id, 0xD000D950, 17)) + ",\"sw\":" + js(str(id, 0xD000D962, 8)) + ",\"variant\":" + js(str(id, 0xD000D96E, 8)) +
            ",\"market\":" + js(str(id, 0xD000D976, 4)) + ",\"part\":" + js(str(id, 0xD000D9A6, 11)) + ",\"hardware\":" + js(str(id, 0xD000D930, 12)) + ",\"programmed\":" + js(prog) +
            ",\"rods_taught\":" + (rods ? "true" : "false") + ",\"hydraulics_learned\":" + (hyd ? "true" : "false") + ",\"clutches_learned\":" + (clu ? "true" : "false") + ",\"rods\":" + v +
            ",\"launch\":[" + std::to_string(le16(&b4[0x494])) + "," + std::to_string(le16(&b4[0x496])) + "],\"need\":" + arr(need, [](const std::string &s) { return js(s); }) + ",\"summary\":" + js(sum) +
            ",\"clutch\":" + lines(cl) + ",\"usage\":" + lines(us) + ",\"checks\":" + lines(checks) + ",\"file\":" + js(file) + "}";
    }
    std::string save(const std::string &name, const Bytes &d) {
        if (dir.empty()) return ""; std::string p = dir + "/" + name; FILE *f = fopen(p.c_str(), "wb"); if (!f) return "";
        bool ok = fwrite(d.data(), 1, d.size(), f) == d.size(); ok = fclose(f) == 0 && ok; if (!ok) { remove(p.c_str()); say("[PDK] could not save " + name); return ""; } return p;
    }
};

} // namespace pdk
