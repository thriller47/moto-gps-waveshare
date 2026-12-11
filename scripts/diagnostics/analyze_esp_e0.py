#!/usr/bin/env python3
"""Summarize one complete ESP32 private REPLAY benchmark (E0).

No GPS data, no network and no firmware changes. Power is optional, measured
externally; CPU percentages are never converted to energy. Exit 2 on incomplete
or inconsistent replay. JSON is suitable for retaining local A/B reports.
"""
import argparse
import csv
import json
import math
from pathlib import Path
import re
import statistics

TAGS = (
    "REPLAY_BEGIN", "REPLAY_DONE", "BENCH_DISPLAY", "BENCH_NAV",
    "BENCH_HEAP", "BENCH_CORE", "BENCH_DONE",
)
ANSI = re.compile(r"\x1b\[[0-?]*[ -/]*[@-~]")
KV = re.compile(r"(\w+)=([^\s;]+)")
BOOT_TAGS = (
    "DISPLAY_PROFILE", "LCD_QSPI", "LCD_SPI_CLOCK", "LVGL_DISPLAY_FORMAT",
    "LVGL_DRAW_BUFFERS", "LVGL_POOL", "LVGL_VERSION", "LVGL_DRAW_TILES",
    "LVGL_ROAD_BANDS", "LVGL_RASTER_PROFILE", "LVGL_FLUSH_PROFILE",
    "LVGL_IRAM_MASKS", "LVGL_IRAM_SWAPPED_FILL", "LVGL_IRAM_LINE",
)

def fields(line):
    return dict(KV.findall(line))

def integer(record, key):
    value = int(record[key])
    if value < 0:
        raise ValueError(f"negative {key}")
    return value

def unique(rows, tag):
    if len(rows) != 1:
        raise ValueError(f"expected exactly one {tag}, found {len(rows)}")
    return rows[0]

def summarize(log):
    lines = ANSI.sub("", log).splitlines()
    begin = [i for i, line in enumerate(lines) if "REPLAY_BEGIN " in line]
    start = unique(begin, "REPLAY_BEGIN")
    done = [i for i, line in enumerate(lines) if "BENCH_DONE " in line]
    end = unique(done, "BENCH_DONE")
    if end <= start or fields(lines[end]).get("replay") != "1":
        raise ValueError("not a completed single-phase replay")
    rows = {tag: [] for tag in TAGS}
    for line in lines[start:end+1]:
        for tag in TAGS:
            if re.search(r"\b" + tag + r"\s", line):
                rows[tag].append(fields(line))
                break
    a = unique(rows["REPLAY_BEGIN"], "REPLAY_BEGIN")
    b = unique(rows["REPLAY_DONE"], "REPLAY_DONE")
    h = a["hash"]
    if not re.fullmatch(r"[a-fA-F0-9]{64}", h) or b["hash"] != h:
        raise ValueError("fixture hash missing or inconsistent")
    duration = integer(a, "duration_ms")
    actual = integer(b, "actual_ms")
    events = integer(a, "events")
    if not duration or not actual or not events:
        raise ValueError("empty replay")
    if integer(b, "planned_ms") != duration or b["events"] != f"{events}/{events}":
        raise ValueError("replay did not submit every event")
    d = unique([x for x in rows["BENCH_DISPLAY"] if x.get("phase") == "0"], "BENCH_DISPLAY phase=0")
    n = unique([x for x in rows["BENCH_NAV"] if x.get("phase") == "0"], "BENCH_NAV phase=0")
    # Initial heap boundary is before REPLAY_BEGIN in firmware.
    heap = [fields(line) for line in lines[:end+1] if "BENCH_HEAP " in line]
    heap = [x for x in heap if (x.get("phase"), x.get("next")) in (("-1","0"),("0","-1"))]
    if len(heap) != 2 or {(x["phase"], x["next"]) for x in heap} != {("-1","0"),("0","-1")}:
        raise ValueError("missing or duplicate replay heap boundaries")
    core = [x for x in rows["BENCH_CORE"] if x.get("phase") == "0"]
    df, dm = integer(d,"frames"), integer(d,"elapsed_ms")
    nf, nm = integer(n,"frames"), integer(n,"elapsed_ms")
    if min(df, dm, nf, nm) <= 0:
        raise ValueError("empty display or navigation window")
    # over34 counts frame intervals, not guaranteed to have frames as
    # their exact denominator; expose count, not a purported percentile.
    errors = [line for line in lines[start:end+1] if re.search(r"\bE\s*\(\d+\)|DMA TX underflow|lock failed|Guru Meditation|panic'ed",line,re.I)]
    # Retain exact relevant configuration strings without boot timestamps.
    profile = {}
    for line in lines[:start]:
        for tag in BOOT_TAGS:
            if re.search(r"\b" + tag + r"\s", line):
                detail = line.split(tag+" ",1)[-1]
                if tag == "LVGL_DRAW_BUFFERS":
                    # Only registered geometry; free heap varies by build.
                    x = fields(detail)
                    if x.get("stage") != "registered":
                        continue
                    detail = {k:x[k] for k in ("actual","count","rows","bytes_each","stride") if k in x}
                profile[tag] = detail
    core_stats = {}
    for k in ("CPU0","CPU1","UI","LVGL","BLE"):
        values = [int(x[k]) for x in core if k in x and 0 <= int(x[k]) <= 100]
        core_stats[k] = {"samples":len(values),"mean_pct":round(statistics.mean(values),2) if values else None}
    result = {
        "fixture":{"hash":h,"mode":a["mode"],"source_start_ms":integer(a,"source_start_ms"),
                   "duration_ms":duration,"events":events},
        "replay":{"actual_ms":actual,"max_late_ms":integer(b,"max_late_ms"),
                  "late_over_100ms":integer(b,"late_over_100ms"),"max_batch":integer(b,"max_batch")},
        "display":{"frames":df,"elapsed_ms":dm,"fps":round(1000*df/dm,3),
                   **{k:integer(d,k) for k in ("render_avg_us","render_max_us","te_avg_us","dma_avg_us","flush_avg_us","over34","te_timeouts")}},
        "navigation":{"frames":nf,"elapsed_ms":nm,"hz":round(1000*nf/nm,3),
                      **{k:integer(n,k) for k in ("projection_avg_us","projection_max_us","lock_max_us","apply_max_us","lock_timeouts")}},
        "heap":{k:min(integer(x,k) for x in heap) for k in ("internal_min","dma_min","psram_min","internal_largest","dma_largest","psram_largest")},
        "core":core_stats, "profile":profile,
        "error_lines":len(errors),
        "reboot_observed":any("ESP-ROM:" in line or "boot: ESP-IDF" in line for line in lines[end+1:]),
        "power":None,
    }
    result["technical_gate"] = (not errors and not result["display"]["te_timeouts"]
        and not result["navigation"]["lock_timeouts"] and not result["replay"]["late_over_100ms"]
        and bool(core) and all(core_stats[k]["samples"] for k in ("CPU0","CPU1")))
    return result

def measured_power(path, duration_s):
    # CSV is aligned by the operator to REPLAY_BEGIN / REPLAY_DONE.
    # Require coverage of the entire measured interval; interpolate its
    # final boundary rather than counting time after the benchmark.
    with path.open(newline="", encoding="utf-8-sig") as file:
        rows = [(float(x["t_s"]),float(x["voltage_v"]),float(x["current_ma"])) for x in csv.DictReader(file)]
    if len(rows)<2 or rows[0][0]!=0 or rows[-1][0]<duration_s:
        raise ValueError("power CSV must cover 0 to actual replay duration")
    if any(not all(math.isfinite(v) for v in x) or x[1]<=0 or x[2]<0 for x in rows):
        raise ValueError("invalid physical power sample")
    if any(b[0]<=a[0] for a,b in zip(rows,rows[1:])):
        raise ValueError("power timestamps must increase")
    charge=energy=max_gap=0.0
    for a,b in zip(rows,rows[1:]):
        if a[0]>=duration_s:
            break
        dt=min(b[0],duration_s)-a[0]
        gap=b[0]-a[0]
        max_gap=max(max_gap,gap)
        f=dt/gap
        i1=a[2]+f*(b[2]-a[2])
        p0=a[1]*a[2]
        p1=p0+f*(b[1]*b[2]-p0)
        charge+=dt*(a[2]+i1)/2
        energy+=dt*(p0+p1)/2
    return {"duration_s":duration_s,"mean_current_ma":round(charge/duration_s,3),
            "mean_power_mw":round(energy/duration_s,3),
            "energy_mwh":round(energy/3600,6),"charge_mah":round(charge/3600,6),
            "max_sample_gap_s":round(max_gap,3)}

def compare(a,b):
    if a["fixture"] != b["fixture"]:
        raise ValueError("fixture mismatch: compare identical replay hashes/windows")
    if not a["profile"] or a["profile"] != b["profile"]:
        raise ValueError("logged display configuration mismatch or missing")
    if not a["technical_gate"] or not b["technical_gate"]:
        raise ValueError("technical gate failed; inspect each run before comparison")
    result={}
    for section,key in (("display","fps"),("display","render_avg_us"),
                        ("navigation","projection_avg_us"),("navigation","hz"),
                        ("heap","internal_min"),("heap","dma_min"),("replay","max_late_ms")):
        x,y=a[section][key],b[section][key]
        result[section+"."+key]={"a":x,"b":y,"delta_pct":round(100*(y-x)/x,3) if x else None}
    if a["power"] is not None and b["power"] is not None:
        for key in ("mean_current_ma","mean_power_mw","energy_mwh"):
            x,y=a["power"][key],b["power"][key]
            result["power."+key]={"a":x,"b":y,"delta_pct":round(100*(y-x)/x,3) if x else None}
    return result

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("log",type=Path)
    parser.add_argument("--power-csv",type=Path)
    parser.add_argument("--compare",type=Path,help="previous JSON report (A); current log is B")
    args=parser.parse_args()
    try:
        # PowerShell captures may be UTF-16LE with BOM.
        raw=args.log.read_bytes()
        log=raw.decode("utf-16" if raw.startswith((b"\xff\xfe",b"\xfe\xff")) else "utf-8-sig",errors="replace")
        report=summarize(log)
        if args.power_csv:
            report["power"]=measured_power(args.power_csv,report["replay"]["actual_ms"]/1000)
        if args.compare:
            report["comparison"]=compare(json.loads(args.compare.read_text(encoding="utf-8-sig")),report)
    except (ValueError,KeyError,TypeError,OSError) as exc:
        parser.exit(2,f"E0 analysis failed: {exc}\n")
    print(json.dumps(report,indent=2,sort_keys=True))
    return 0 if report["technical_gate"] else 1

if __name__=="__main__":
    raise SystemExit(main())
