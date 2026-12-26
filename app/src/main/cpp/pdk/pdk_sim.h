// A simulated PDK 3000 control unit (made-up learned data) for the demo mode and the tests. It follows the real
// firmware's rules: sessions 81/89/86/85, reading memory only in 86 after the unlock, routines only in 89/86, teach-in
// refused with a condition word, the flasher's own read addresses.
#pragma once
#include "../engine/bus.h"
#include "../engine/seedkey.h"
#include "eeprom_decode.h"

#include <cmath>
#include <deque>
#include <map>
#include <vector>

namespace pdk {

class SimTcu : public pt::Bus {
    std::deque<std::vector<uint8_t>> q; uint8_t sess = 0x81; bool unlocked = false; uint16_t seed = 0x1200; uint32_t up = 0; std::map<uint8_t, int> polls;
    static void w16(std::vector<uint8_t> &v, size_t o, int x) { v[o] = x & 0xFF; v[o + 1] = x >> 8 & 0xFF; }
public:
    std::vector<uint8_t> mem = std::vector<uint8_t>(0xE000, 0), flash, dflash;   // RAM from 0xD0000000; optional images
    std::vector<uint8_t> dtcs = {0x17, 0x31, 0x20, 0x18, 0x72, 0x60};             // P1731 stored, P1872 present
    int rpm = 700, oil = 72, teachPolls = 4, keysSent = 0; double kmh = 0; bool leverP = true, hydValid = false, rejectKey = false, animate = false, inFlasher = false;
    int lag = 2;                                                               // the complement belongs to the sample before, as on the car
    std::vector<std::vector<uint8_t>> log;

    SimTcu() { learned(true); live(0); }
    // The EEPROM mirror: identification and adaptation blocks. taught = shift rods taught.
    void learned(bool taught) {
        auto text = [&](uint32_t a, const std::string &s) { for (size_t i = 0; i < s.size(); i++) mem[a - 0xD0000000u + i] = (uint8_t)s[i]; };
        text(0xD000D950, "WP0ZZ__7_CL012345"); text(0xD000D962, "G088    "); text(0xD000D96E, "G088G4YB"); text(0xD000D976, "RW01"); text(0xD000D9A6, "97061838736"); text(0xD000D930, "5WP54023CG  ");
        mem[0xD99A] = 0x12; mem[0xD99B] = 0x03; mem[0xD99C] = 0x11;
        static const double R[4][5] = {{0.05, 9.12, 2.05, -9.31, -2.11}, {-0.11, 8.94, 1.98, -9.02, -2.20}, {0.08, 9.40, 2.31, -8.88, -1.94}, {0.02, 9.05, 2.12, -9.20, -2.07}}; static const double D[5] = {0, 7.5, 2, -7.5, -2};
        for (int r = 0; r < 4; r++) for (int k = 0; k < 5; k++) w16(mem, 0xC790 + 0x208 + 12 * r + 2 * k, (int)std::lround((taught ? R[r][k] : D[k]) * 256));
        w16(mem, 0xC790 + 0x238, taught ? 0xA55A : 0);
        for (int k = 0; k < 2; k++) { w16(mem, 0xC790 + 0x102 + 2 * k, 60 + 12 * k); w16(mem, 0xC790 + 0x106 + 2 * k, 55 + 12 * k); w16(mem, 0xC790 + 0x1E6 + 2 * k, 0x0101); for (int i = 0; i < 4; i++) w16(mem, 0xC790 + 0x10C + 8 * k + 2 * i, 28 - 5 * i - k); }
        hydraulics(hydValid); w16(mem, 0xC790 + 0x494, 3); w16(mem, 0xC790 + 0x496, 3);
        auto pair = [&](int o, int c, uint32_t v) { for (int i = 0; i < 4; i++) { mem[0xD190 + o + i] = v >> 8 * i & 0xFF; mem[0xD190 + c + i] = ~v >> 8 * i & 0xFF; } };
        pair(0x20, 0x24, 123456); pair(0x28, 0x2C, 98765); pair(0xCC, 0xD8, 3600 * 1200); pair(0xD0, 0xDC, 3600 * 900); pair(0xD4, 0xE0, 3600 * 400);
    }
    void hydraulics(bool ok) { hydValid = ok; uint32_t v = ok ? 0x2002A809 : 0; for (int i = 0; i < 4; i++) mem[0xC790 + 0x79E + i] = v >> 8 * i & 0xFF; }
    // Sensor block for a rod position (mm) per rod; 50 % duty = 0 mm, 3.4 % per mm.
    void rods(const double *mm) {
        for (int i = 0; i < 4; i++) { int d = (int)std::lround((50 + mm[i] * 3.4) / 100 * 32768), p = (int)std::lround(mm[i] * 256);
            w16(mem, 0x271C + 2 * i, d); w16(mem, 0x2724 + 2 * i, d); w16(mem, 0x272C + 2 * i, p); w16(mem, 0x2734 + 2 * i, ~(p + lag)); w16(mem, 0x980C + 2 * i, p); w16(mem, 0x9758 + 2 * i, 0x5A00 + i); mem[0x3212 + i] = d < 2621 || d > 30147 ? 8 : 0; }
    }
    void live(double t) {
        double mm[4]; for (int i = 0; i < 4; i++) { double s = std::sin(t / 2.2 + i * 1.6); mm[i] = animate ? (s > 0.6 ? 9.1 : s < -0.6 ? -9.0 : 0.05) + 0.03 * std::sin(9 * t + i) : 0.05 * i; }
        rods(mm);
        for (int i = 0; i < 7; i++) w16(mem, 0x2760 + 2 * i, 0);   // measured currents read 0 on the car
        for (int i = 0; i < 3; i++) w16(mem, 0x277A + 2 * i, 4200 + 900 * i + (int)(300 * std::sin(t * 1.3 + i)));
        w16(mem, 0x2792, 5010); w16(mem, 0x2794, 8480); for (int i = 0; i < 4; i++) w16(mem, 0x27C0 + 2 * i, 13500 - 40 * i); w16(mem, 0x27D0, 13800); for (int i = 0; i < 7; i++) w16(mem, 0x1698 + 0x38 * i, 3000 + 700 * i + (int)(200 * std::sin(t + i)));
        w16(mem, 0x3DCA, 120); w16(mem, 0x3DCE, rpm * 4); w16(mem, 0x3DDE, (int)(kmh * 100)); mem[0x290E] = (uint8_t)(oil + 40);
    }
    bool open() override { return true; }
    void close() override {}
    bool recvRaw(std::vector<uint8_t> &o, unsigned) override { if (q.empty()) return false; o = q.front(); q.pop_front(); return true; }
    bool sendRaw(const std::vector<uint8_t> &p) override { q.clear(); log.push_back(p); q.push_back(answer(p)); return true; }

private:
    std::vector<uint8_t> nrc(uint8_t s, uint8_t c) { return {0x7F, s, c}; }
    uint32_t condWord(uint8_t lid) {
        uint32_t w = 0xFFFFFFFF; auto no = [&](int bit, bool ok) { if (!ok) w &= ~(1u << bit); };
        if (lid == 0x20) { no(2, rpm >= 350); no(3, kmh < 1); no(4, leverP); no(18, oil >= 35 && oil <= 100); }
        if (lid == 0x21) { no(2, oil >= 60 && oil <= 100); no(3, rpm >= 300 && rpm <= 900); no(5, leverP); no(12, hydValid); }
        if (lid == 0x22) { no(2, rpm >= 400 && rpm <= 1000); no(3, leverP); no(7, oil >= 60 && oil <= 110); }
        return w;
    }
    std::vector<uint8_t> answer(const std::vector<uint8_t> &p) {
        if (p.empty()) return {}; uint8_t s = p[0]; size_t n = p.size(); if (animate) live(pt::nowMs() / 1000.0);
        switch (s) {
        case 0x3E: return {0x7E, 0x01};
        case 0x10:
            if (n != 2) return nrc(s, 0x12); if (inFlasher && p[1] != 0x85) return nrc(s, 0x12);
            if (p[1] == 0x86 && (!unlocked || sess == 0x81)) return nrc(s, 0x33);
            if (p[1] == 0x85) { if (!unlocked) return nrc(s, 0x33); if (rpm || kmh > 0) return nrc(s, 0x22); inFlasher = true; }
            else if (p[1] != 0x81 && p[1] != 0x89 && p[1] != 0x86) return nrc(s, 0x12);
            if (p[1] == 0x81) unlocked = false; sess = p[1]; return {0x50, p[1]};
        case 0x27: {
            if (sess == 0x81) return nrc(s, 0x11);
            if (n == 2 && p[1] == 1) { seed += 0x1235; return {0x67, 1, (uint8_t)(seed >> 8), (uint8_t)seed}; }
            if (n != 4 || p[1] != 2) return nrc(s, 0x12);
            keysSent++; std::vector<uint8_t> k; const sk::Key *key = sk::find("ASAM_seedkey_PDK");
            if (rejectKey || !key || !sk::compute(*key, {(uint8_t)(seed >> 8), (uint8_t)seed}, k) || k[0] != p[2] || k[1] != p[3]) return nrc(s, 0x35);
            unlocked = true; return {0x67, 2}; }
        case 0x1A: { if (n != 2) return nrc(s, 0x12); std::string t = p[1] == 0x9B ? "970 PDK 3000  G088" : p[1] == 0x91 ? "97061827035" : p[1] == 0x92 ? "5WP54023CG" : ""; if (t.empty()) return nrc(s, 0x12); std::vector<uint8_t> r = {0x5A, p[1]}; r.insert(r.end(), t.begin(), t.end()); return r; }
        case 0x18: { std::vector<uint8_t> r = {0x58, (uint8_t)(dtcs.size() / 3)}; r.insert(r.end(), dtcs.begin(), dtcs.end()); return r; }
        case 0x17: {
            for (size_t i = 0; i + 2 < dtcs.size(); i += 3) if (n == 3 && dtcs[i] == p[1] && dtcs[i + 1] == p[2]) {
                // event 42 -> list 20 (P1872 style), event 97 -> list 23 (rods); mileage 123450 km
                bool rod = p[1] == 0x17; std::vector<uint8_t> r = {0x57, 1, p[1], p[2], dtcs[i + 2], 3, 0, (uint8_t)(rod ? 97 : 11), 0, 0, 0, 0, 0x30, 0x39};
                std::vector<uint8_t> f = rod ? std::vector<uint8_t>{0x73, 0x40, 0x41, 0x42, 0x43, 0x44, 0x45, 0x12, 120, 119, 200, 121} : std::vector<uint8_t>{0x01, 0xF4, 0x02, 0x08, 0x01, 0xE0, 0x01, 0xDC, 0x01, 0x90, 0x01, 0x01};
                r.insert(r.end(), f.begin(), f.end()); return r; }
            return {0x57, 0}; }
        case 0x14: if (sess != 0x89 && sess != 0x86) return nrc(s, 0x11); if (n != 3) return nrc(s, 0x12); dtcs.clear(); return {0x54, 0xFF, 0x00};
        case 0x23:
            if (inFlasher) {
                if (n != 5) return nrc(s, 0x12); uint32_t a = p[1] << 16 | p[2] << 8 | p[3]; const std::vector<uint8_t> *src = &flash;
                if (a >= 0xE00000) { src = &dflash; a = (a & 0x10000 ? 0x4000 : 0) + (a & 0xFFFF); }
                if (a + p[4] > src->size() || !p[4]) return nrc(s, 0x31); std::vector<uint8_t> r = {0x63}; r.insert(r.end(), src->begin() + a, src->begin() + a + p[4]); return r; }
            if (sess != 0x86) return nrc(s, 0x11); if (!unlocked) return nrc(s, 0x33); if (n != 5 || !p[4]) return nrc(s, 0x12);
            { uint32_t o = p[2] << 8 | p[3]; if (o + p[4] > mem.size() || (p[1] == 1) != (o <= 0xD18B) || (o <= 0xD18B && o + p[4] > 0xD18C) || p[1] < 1 || p[1] > 2) return nrc(s, 0x31); std::vector<uint8_t> r = {0x63}; r.insert(r.end(), mem.begin() + o, mem.begin() + o + p[4]); return r; }
        case 0x35: if (!inFlasher || flash.size() < 0x1FE00) return nrc(s, 0x33); if (p != std::vector<uint8_t>{0x35, 0x01, 0xC0, 0, 0, 0, 0x3E, 0}) return nrc(s, 0x31); up = 0x1C000; return {0x75, 0xFF};
        case 0x36: { if (!up || n != 1) return nrc(s, 0x24); uint32_t m = std::min<uint32_t>(254, 0x1FE00 - up); if (!m) return nrc(s, 0x53); std::vector<uint8_t> r = {0x76}; r.insert(r.end(), flash.begin() + up, flash.begin() + up + m); up += m; return r; }
        case 0x37: up = 0; return {0x77};
        case 0x31:
            if (sess != 0x89 && sess != 0x86) return nrc(s, 0x11); if (n == 4 && p[1] == 0xD0) { if (rpm) return nrc(s, 0x22); polls[0xD0] = 0; return {0x71, 0xD0}; }
            if (n != 2 || p[1] < 0x20 || p[1] > 0x22) return nrc(s, 0x12); if (condWord(p[1]) != 0xFFFFFFFF) return nrc(s, 0x22); polls[p[1]] = 0; return {0x71, p[1]};
        case 0x32: polls.erase(p[1]); return {0x72, p[1]};
        case 0x33: {
            uint32_t w = p[1] == 0xD0 ? 0xFFFFFFFF : condWord(p[1]); bool on = polls.count(p[1]); int k = on ? ++polls[p[1]] : 0, st = !on ? 3 : k >= teachPolls ? 2 : 1;
            if (st == 2 && p[1] == 0x20) learned(true); if (st == 2 && p[1] == 0x22) hydraulics(true);
            std::vector<uint8_t> r = {0x73, p[1], (uint8_t)st, (uint8_t)(w >> 24), (uint8_t)(w >> 16), (uint8_t)(w >> 8), (uint8_t)w, 0, 0, 0, (uint8_t)k, (uint8_t)(k * 20)};
            for (int i = 0; i < 4; i++) { int v = p[1] == 0x20 ? (int)(256 * (k % 2 ? 9.1 : -9.0)) : 300 + 10 * i; r.push_back(v >> 8 & 0xFF); r.push_back(v & 0xFF); } return r; }
        }
        return nrc(s, 0x11);
    }
};

} // namespace pdk
