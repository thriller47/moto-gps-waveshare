"""Check actual linked placement of the pinned LVGL line rasterizer.

Run in the ESP-IDF Python environment (pyelftools). A missing or renamed
public symbol or unexpected out-of-line helper fails the experiment.
"""
import argparse
from elftools.elf.elffile import ELFFile


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("elf")
    parser.add_argument("--mode", choices=("Off", "On"), required=True)
    args = parser.parse_args()
    expected = ".iram0.text" if args.mode == "On" else ".flash.text"
    with open(args.elf, "rb") as stream:
        elf = ELFFile(stream)
        symtab = elf.get_section_by_name(".symtab")
        if symtab is None:
            raise SystemExit("L4B requires the unstripped application ELF")
        names = ("draw_line_skew", "draw_line_hor", "draw_line_ver", "lv_draw_sw_line")
        found = {name: [] for name in names}
        for sym in symtab.iter_symbols():
            if sym["st_info"]["type"] != "STT_FUNC":
                continue
            index = sym["st_shndx"]
            if not isinstance(index, int):
                continue
            for name in names:
                if sym.name == name or sym.name.startswith(name + "."):
                    section = elf.get_section(index).name
                    found[name].append((sym.name, section, sym["st_size"], sym["st_value"]))
        # The user's MAP (IDF 5.5.6) contains a single 0x6ca-byte
        # lv_draw_sw_line body; all three internal helpers are inlined.
        # Fail closed if this assumption changes in a future compiler.
        for name in names[:-1]:
            if found[name]:
                raise SystemExit(f"L4B unexpected separate helper {name}: {found[name]!r}")
        entries = found["lv_draw_sw_line"]
        if len(entries) != 1 or entries[0][0] != "lv_draw_sw_line":
            raise SystemExit(f"L4B expected one exact lv_draw_sw_line, got {entries!r}")
        symbol, section, size, address = entries[0]
        if section != expected or size <= 0:
            raise SystemExit(f"L4B placement mismatch: {symbol} {section} {size}B; expected {expected}")
        print(f"LVGL_IRAM_LINE_ELF symbol={symbol} section={section} size={size} address=0x{address:x}")
    print(f"LVGL_IRAM_LINE_ELF requested={args.mode} actual={expected} verification=PASS")


if __name__ == "__main__":
    main()
