"""L7A: verify effective LVGL-only optimization and L6 ELF placement.

Run from the ESP-IDF project directory with its Python environment.
Do not infer compiler inlining from the previous L4B experiment.
"""
import argparse
import json
from pathlib import Path
import re

OPT = re.compile(r'(?<!\S)-O(?:[0-9]+|s|g|z|fast)?(?!\S)')
UNSAFE = re.compile(r'(?<!\S)(?:-ffast-math|-funsafe-math-optimizations|-ffinite-math-only|-fassociative-math|-freciprocal-math|-fno-signed-zeros|-Ofast)(?!\S)')


def check_commands(path, mode):
    lvgl_root = (Path(__file__).resolve().parents[2] / "third_party" / "lvgl").resolve()
    entries = json.loads(Path(path).read_text(encoding="utf-8-sig"))
    lvgl_count = other_count = 0
    required = {
        "lv_draw_sw_line.c": 0,
        "lv_draw_sw_mask.c": 0,
        "lv_draw_sw_blend_to_rgb565_swapped.c": 0,
        "moto_nav_ui.cpp": 0,
    }
    for entry in entries:
        source = (Path(entry["directory"]) / entry["file"]).resolve()
        if source.suffix.lower() not in (".c", ".cc", ".cpp", ".cxx"):
            continue
        command = entry.get("command") or " ".join(entry["arguments"])
        flags = OPT.findall(command)
        effective = flags[-1] if flags else None
        in_lvgl = source.is_relative_to(lvgl_root)
        if in_lvgl:
            lvgl_count += 1
            if effective != "-" + mode or UNSAFE.search(command):
                raise SystemExit(f"L7A LVGL unexpected flags: {source}: {flags!r}")
        else:
            other_count += 1
            if "-O3" in flags or "-Ofast" in flags:
                raise SystemExit(f"L7A optimization outside LVGL: {source}: {flags!r}")
        if source.name in required:
            expected_lvgl = source.name != "moto_nav_ui.cpp"
            if in_lvgl != expected_lvgl or effective != ("-" + mode if in_lvgl else "-O2"):
                raise SystemExit(f"L7A required TU mismatch: {source}: {flags!r}")
            if UNSAFE.search(command):
                raise SystemExit(f"L7A unsafe math flags: {source}")
            required[source.name] += 1
            print(f"LVGL_OPT_TU file={source.name} flags={' '.join(flags)} effective={effective}")
    if not lvgl_count or not other_count or any(count != 1 for count in required.values()):
        raise SystemExit(f"L7A missing/duplicate required TU: {required!r}")
    print(f"LVGL_OPT_CHECK mode={mode} lvgl_tus={lvgl_count} other_tus={other_count} verification=PASS")


def check_elf(path):
    from elftools.elf.elffile import ELFFile

    expected = {
        "lv_draw_sw_mask_apply": ".iram0.text",
        "lv_draw_sw_blend_color_to_rgb565_swapped": ".iram0.text",
        "lv_draw_sw_blend_image_to_rgb565_swapped": ".flash.text",
        "lv_draw_sw_line": ".flash.text",
    }
    with open(path, "rb") as stream:
        elf = ELFFile(stream)
        symtab = elf.get_section_by_name(".symtab")
        if symtab is None:
            raise SystemExit("L7A requires unstripped ELF")
        found = {name: [] for name in expected}
        for sym in symtab.iter_symbols():
            index = sym["st_shndx"]
            if sym["st_info"]["type"] != "STT_FUNC" or not isinstance(index, int):
                continue
            for name in expected:
                if sym.name == name or sym.name.startswith(name + "."):
                    found[name].append((sym.name, elf.get_section(index).name, sym["st_size"]))
        for name, section in expected.items():
            entries = found[name]
            if sum(sym == name for sym, _, _ in entries) != 1:
                raise SystemExit(f"L7A expected one exact {name}: {entries!r}")
            for sym, actual, size in entries:
                if actual != section or size <= 0:
                    raise SystemExit(f"L7A placement mismatch: {sym} {actual} {size}B; expected {section}")
                print(f"LVGL_OPT_ELF symbol={sym} section={actual} size={size}")
    print("LVGL_OPT_ELF verification=PASS")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("commands")
    parser.add_argument("--mode", required=True, choices=("O2", "O3"))
    parser.add_argument("--elf")
    args = parser.parse_args()
    check_commands(args.commands, args.mode)
    if args.elf:
        check_elf(args.elf)


if __name__ == "__main__":
    main()
