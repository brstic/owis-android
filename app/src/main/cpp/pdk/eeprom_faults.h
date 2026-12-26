// The fault memory in an EEPROM file of the PDK 3000 (block 6): 12 slots of 40 bytes with the event, its fault type, a
// running number and two freeze frames (first and last time). Unlike the diagnostic answer the values are little-endian.
#pragma once
#include "dtc_events.h"
#include "pdk.h"

namespace pdk {
// b6 = the block's payload. {"known":bool,"faults":[{no,event,type,code,text,hint,first:[…],last:[…]}]}, newest first.
// known = false: the software is not one of those whose event table is known, so the codes stay empty.
inline std::string storedFaults(const Bytes &b6, const std::string &sw) {
    struct Row { int no; std::string json; }; std::vector<Row> rows; const bool g088 = sw == "G088", known = g088 || sw == "G070" || sw == "G064";
    auto items = [](const std::vector<Item> &v) { return arr(v, [](const Item &i) { return "{\"name\":" + js(i.name) + ",\"value\":" + js(i.value) + ",\"unit\":" + js(i.unit) + "}"; }); };
    for (size_t o = 0x12; rows.size() < 12 && o + 40 <= b6.size() && o < 0x12 + 12 * 40; o += 40) {
        const uint8_t *p = b6.data() + o; int ev = le16(p), ty = le16(p + 2); if (!ev) continue;
        uint16_t code = known ? dtcOfEvent(ev, ty, g088) : 0; Fault f; if (code) f = faultOf(code, 0);
        int list = ev <= (int)sizeof EVT_LIST ? EVT_LIST[ev - 1] : 255; std::vector<Item> first, last;
        if (list < 24) { first = snapshot(list, p + 12, true); last = snapshot(list, p + 26, true); }
        rows.push_back({p[9], "{\"no\":" + std::to_string(p[9]) + ",\"event\":" + std::to_string(ev) + ",\"type\":" + std::to_string(ty) + ",\"code\":" + js(code ? pcode(code) : "") + ",\"text\":" + js(f.text) +
            ",\"hint\":" + js(f.hint) + ",\"first\":" + items(first) + ",\"last\":" + items(last) + "}"});
    }
    std::stable_sort(rows.begin(), rows.end(), [](const Row &a, const Row &b) { return a.no > b.no; });
    return std::string("{\"known\":") + (known ? "true" : "false") + ",\"faults\":" + arr(rows, [](const Row &r) { return r.json; }) + "}";
}
}
