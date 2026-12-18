#!/usr/bin/env python3
"""Reference logbook importer for FlightTimeApp Crew Jobs.

This file is the executable form of the import rules in CREW_JOBS_SPEC.md.
The iOS (Swift) and Android (Kotlin) importers must give the same output as
this script on every file in fixtures/. Expected outputs are stored next to
each fixture as <name>.expected.json.

    python3 logbook_import_reference.py fixtures/foreflight.csv   # print result
    python3 logbook_import_reference.py --check                   # verify all fixtures
"""
import json
import math
import os
import re
import sys

TYPE = ["typecode", "aircrafttype", "actype", "acmodel", "aircraftmodel", "icaotype", "model", "type"]
REG = ["aircraftid", "registration", "reg", "tailnumber", "acreg", "aircraftreg", "aircraftregistration"]
TOTAL = ["totaltime", "timetotal", "totalflighttime", "totalhours", "total", "flighttime",
         "blocktime", "totalduration", "duration", "hours"]
PIC = ["pic", "timepic", "pictime", "p1", "pilotincommand", "timep1"]
SIC = ["sic", "timesic", "sictime", "p2", "copilot", "timecopilot", "secondincommand", "timep2"]
PICUS = ["picus", "timepicus", "p1us", "timep1us"]
POSITIONS = ["CPT", "FO", "SO", "CC", "OTHER"]


def norm_header(cell):
    return re.sub(r"[^a-z0-9]", "", cell.lower())


def detect_delimiter(text):
    counts = {"\t": 0, ";": 0, ",": 0}
    lines = [l for l in text.split("\n") if l.strip()][:20]
    for line in lines:
        quoted = False
        for ch in line:
            if ch == '"':
                quoted = not quoted
            elif not quoted and ch in counts:
                counts[ch] += 1
    best = "\t"
    for d in ["\t", ";", ","]:  # tie order: tab, semicolon, comma
        if counts[d] > counts[best]:
            best = d
    return best


def parse_rows(text, delim):
    rows, row, cell, quoted, i = [], [], [], False, 0
    while i < len(text):
        ch = text[i]
        if quoted:
            if ch == '"':
                if i + 1 < len(text) and text[i + 1] == '"':
                    cell.append('"')
                    i += 1
                else:
                    quoted = False
            else:
                cell.append(ch)
        else:
            if ch == '"':
                quoted = True
            elif ch == delim:
                row.append("".join(cell))
                cell = []
            elif ch == "\n":
                row.append("".join(cell))
                rows.append(row)
                row, cell = [], []
            elif ch == "\r":
                pass
            else:
                cell.append(ch)
        i += 1
    if cell or row:
        row.append("".join(cell))
        rows.append(row)
    return rows


def find_col(header, synonyms):
    for s in synonyms:
        for j, h in enumerate(header):
            if h == s:
                return j
    return None


def cell_at(row, j):
    if j is None or j >= len(row):
        return ""
    return row[j].strip()


def is_blank(row):
    return all(not c.strip() for c in row)


def parse_time(cell, minutes):
    s = cell.strip()
    if not s:
        return 0.0
    if ":" in s:
        parts = s.split(":")
        try:
            h = int(parts[0]) if parts[0].strip() else 0
            m = int(parts[1]) if len(parts) > 1 and parts[1].strip() else 0
        except ValueError:
            return 0.0
        return max(0.0, h + m / 60.0)
    s = s.replace(" ", "")
    if "," in s and "." not in s:
        s = s.replace(",", ".")
    elif "," in s:
        s = s.replace(",", "")
    try:
        v = float(s)
    except ValueError:
        return 0.0
    if math.isnan(v) or v < 0:
        return 0.0
    return v / 60.0 if minutes else v


def round1(x):
    return math.floor(x * 10 + 0.5) / 10


def import_logbook(raw_bytes, unit="auto", default_position="OTHER"):
    if raw_bytes.startswith(b"\xff\xfe") or raw_bytes.startswith(b"\xfe\xff"):
        text = raw_bytes.decode("utf-16")
    else:
        text = raw_bytes.decode("utf-8", errors="replace")
    text = text.lstrip("﻿")
    delim = detect_delimiter(text)
    rows = parse_rows(text, delim)
    norm = [[norm_header(c) for c in r] for r in rows]

    hi = None
    for i, h in enumerate(norm):
        if find_col(h, TOTAL) is not None and (find_col(h, TYPE) is not None or find_col(h, REG) is not None):
            hi = i
            break
    if hi is None:
        return {"error": "no_header"}
    header = norm[hi]
    c_type, c_reg = find_col(header, TYPE), find_col(header, REG)
    c_total = find_col(header, TOTAL)
    c_pic, c_sic, c_picus = find_col(header, PIC), find_col(header, SIC), find_col(header, PICUS)

    reg_map = {}
    if c_type is None and c_reg is not None:
        for i, h in enumerate(norm):
            if i == hi:
                continue
            mr, mt = find_col(h, REG), find_col(h, TYPE)
            if mr is not None and mt is not None:
                for r in rows[i + 1:]:
                    if is_blank(r):
                        break
                    reg = cell_at(r, mr).upper()
                    if reg:
                        reg_map[reg] = cell_at(r, mt).upper()
                break

    data = [r for r in rows[hi + 1:] if not is_blank(r)]
    data = [r for r in data if not norm_header(next((c for c in r if c.strip()), "")).startswith("total")]

    if unit == "auto":
        minutes = "min" in header[c_total]
        if not minutes:
            vals = [cell_at(r, c_total) for r in data]
            vals = [v for v in vals if v and ":" not in v]
            if vals and all(re.fullmatch(r"\d+", v) for v in vals):
                nums = sorted(int(v) for v in vals)
                minutes = nums[len(nums) // 2] > 24
    else:
        minutes = unit == "minutes"

    has_roles = c_pic is not None or c_sic is not None or c_picus is not None
    sums, total, flights = {}, 0.0, 0

    def add(t, pos, h):
        if h > 0:
            sums[(t, pos)] = sums.get((t, pos), 0.0) + h

    for r in data:
        if c_type is not None:
            t = cell_at(r, c_type).upper()
        else:
            t = reg_map.get(cell_at(r, c_reg).upper(), "")
        t = t or "UNKNOWN"
        T = parse_time(cell_at(r, c_total), minutes)
        P = parse_time(cell_at(r, c_pic), minutes) if c_pic is not None else 0.0
        S = parse_time(cell_at(r, c_sic), minutes) if c_sic is not None else 0.0
        U = parse_time(cell_at(r, c_picus), minutes) if c_picus is not None else 0.0
        if has_roles:
            add(t, "CPT", P)
            add(t, "FO", S + U)
            add(t, "OTHER", T - P - S - U if T - P - S - U > 0.0001 else 0.0)
            T = max(T, P + S + U)
        else:
            add(t, default_position, T)
        if T > 0:
            flights += 1
        total += T

    entries = [{"type": t, "position": p, "hours": round1(h)} for (t, p), h in sums.items()]
    entries = [e for e in entries if e["hours"] > 0]
    entries.sort(key=lambda e: (e["type"], POSITIONS.index(e["position"])))
    return {
        "delimiter": {"\t": "tab", ";": "semicolon", ",": "comma"}[delim],
        "unit": "minutes" if minutes else "decimal",
        "flights": flights,
        "totalHours": round1(total),
        "entries": entries,
    }


def main():
    here = os.path.dirname(os.path.abspath(__file__))
    fx = os.path.join(here, "fixtures")
    if sys.argv[1:] == ["--check"]:
        bad = 0
        for name in sorted(os.listdir(fx)):
            if name.endswith(".expected.json"):
                continue
            exp_path = os.path.join(fx, name + ".expected.json")
            with open(os.path.join(fx, name), "rb") as f:
                got = import_logbook(f.read())
            with open(exp_path) as f:
                exp = json.load(f)
            ok = got == exp
            bad += 0 if ok else 1
            print(("PASS " if ok else "FAIL ") + name)
            if not ok:
                print("  got", json.dumps(got))
        sys.exit(1 if bad else 0)
    with open(sys.argv[1], "rb") as f:
        print(json.dumps(import_logbook(f.read()), indent=1))


if __name__ == "__main__":
    main()
