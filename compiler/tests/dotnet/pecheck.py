#!/usr/bin/env python3
"""Check that a file is a CLI image: DOS and PE headers, the CLI runtime header, the IL-only flag, and a BSJB metadata root.

Program assemblies pass --require-entry. A library may have a zero entry token. Stdlib only.
"""
import struct, sys

PE32 = 0x10B
PE32_PLUS = 0x20B
DLL = 0x2000
ILONLY = 0x1
CLI_INDEX = 14
MACHINES = {0x14C, 0x8664, 0xAA64}


class CliError(Exception):
    pass


def _u16(buf, off):
    return struct.unpack_from("<H", buf, off)[0]


def _u32(buf, off):
    return struct.unpack_from("<I", buf, off)[0]


def _need(buf, off, n):
    if off < 0 or n < 0 or off + n > len(buf):
        raise CliError("truncated PE")


def validate(path, require_entry=False):
    """Return a dict describing the CLI header, or raise CliError."""
    try:
        buf = open(path, "rb").read()
    except OSError as e:
        raise CliError(str(e)) from e
    return validate_bytes(buf, require_entry=require_entry)


def validate_bytes(buf, require_entry=False):
    if len(buf) < 0x40 or buf[:2] != b"MZ":
        raise CliError("missing MZ header")
    e = _u32(buf, 0x3C)
    _need(buf, e, 24)
    if buf[e:e + 4] != b"PE\0\0":
        raise CliError("missing PE signature")
    machine = _u16(buf, e + 4)
    sections = _u16(buf, e + 6)
    opt_size = _u16(buf, e + 20)
    characteristics = _u16(buf, e + 22)
    if machine not in MACHINES:
        raise CliError(f"unknown machine {machine:#x}")
    if sections < 1 or opt_size < 96:
        raise CliError("PE optional header or section table is missing")
    if characteristics & DLL == 0:
        raise CliError("image is not a DLL")
    opt = e + 24
    _need(buf, opt, opt_size)
    magic = _u16(buf, opt)
    if magic == PE32:
        number = _u32(buf, opt + 92)
        directories = opt + 96
    elif magic == PE32_PLUS:
        number = _u32(buf, opt + 108)
        directories = opt + 112
    else:
        raise CliError(f"unknown optional header {magic:#x}")
    if number <= CLI_INDEX or directories + (CLI_INDEX + 1) * 8 > opt + opt_size:
        raise CliError("CLI data directory is missing")
    cli_rva, cli_size = struct.unpack_from("<II", buf, directories + CLI_INDEX * 8)
    if cli_rva == 0 or cli_size < 72:
        raise CliError("CLI runtime header is missing")
    section = opt + opt_size
    _need(buf, section, sections * 40)

    def file_offset(rva, size):
        for i in range(sections):
            base = section + i * 40
            virtual_size, virtual, raw_size, raw = struct.unpack_from("<IIII", buf, base + 8)
            span = max(virtual_size, raw_size)
            if virtual <= rva and rva + size <= virtual + span and raw_size > 0:
                off = raw + (rva - virtual)
                _need(buf, off, size)
                return off
        raise CliError(f"RVA {rva:#x} is not in a section")

    cli = file_offset(cli_rva, 72)
    cb = _u32(buf, cli)
    if cb < 72 or cb > cli_size:
        raise CliError("CLI header size is wrong")
    major, minor = _u16(buf, cli + 4), _u16(buf, cli + 6)
    if major < 2:
        raise CliError("CLI runtime version is older than 2")
    meta_rva, meta_size = _u32(buf, cli + 8), _u32(buf, cli + 12)
    flags = _u32(buf, cli + 16)
    entry = _u32(buf, cli + 20)
    if flags & ILONLY == 0:
        raise CliError("CLI flags are not IL-only")
    if meta_rva == 0 or meta_size < 16:
        raise CliError("CLI metadata root is missing")
    if require_entry and entry == 0:
        raise CliError("CLI entry point is missing")
    meta = file_offset(meta_rva, 16)
    if buf[meta:meta + 4] != b"BSJB":
        raise CliError("metadata signature is not BSJB")
    version_length = _u32(buf, meta + 12)
    if version_length < 4 or version_length > 256 or version_length % 4 != 0:
        raise CliError("metadata version string is invalid")
    _need(buf, meta, 16 + version_length)
    return {
        "machine": machine,
        "magic": magic,
        "flags": flags,
        "entry": entry,
        "runtime": (major, minor),
    }


def _sample():
    """One section, a 72-byte CLI header, and a BSJB root. Enough for the parser."""
    opt = bytearray(224)
    struct.pack_into("<H", opt, 0, PE32)
    struct.pack_into("<I", opt, 92, 16)
    struct.pack_into("<II", opt, 208, 0x2000, 72)
    section = bytearray(40)
    section[:5] = b".text"
    struct.pack_into("<IIII", section, 8, 0x200, 0x2000, 0x200, 0x200)
    coff = bytearray(20)
    struct.pack_into("<HH", coff, 0, 0x14C, 1)
    struct.pack_into("<HH", coff, 16, len(opt), DLL | 0x0002)
    pe = b"PE\0\0" + bytes(coff) + bytes(opt) + bytes(section)
    blob = bytearray(0x400)
    blob[:2] = b"MZ"
    struct.pack_into("<I", blob, 0x3C, 0x80)
    blob[0x80:0x80 + len(pe)] = pe
    struct.pack_into("<IHHIIII", blob, 0x200, 72, 2, 5, 0x2048, 32, ILONLY, 0x06000001)
    blob[0x248:0x24C] = b"BSJB"
    struct.pack_into("<HHI", blob, 0x24C, 1, 1, 0)
    version = b"v4.0.30319\0\0"
    struct.pack_into("<I", blob, 0x254, len(version))
    blob[0x258:0x258 + len(version)] = version
    return bytes(blob)


def self_test():
    info = validate_bytes(_sample(), require_entry=True)
    if info["entry"] != 0x06000001 or info["machine"] != 0x14C:
        raise CliError("sample image parsed to the wrong header")
    library = bytearray(_sample())
    struct.pack_into("<I", library, 0x214, 0)
    validate_bytes(bytes(library), require_entry=False)
    try:
        validate_bytes(bytes(library), require_entry=True)
    except CliError:
        pass
    else:
        raise CliError("a library entry point was accepted as a program")
    for bad in (b"", b"MZ" + b"\0" * 64, _sample()[:0x100]):
        try:
            validate_bytes(bad, require_entry=True)
        except CliError:
            pass
        else:
            raise CliError("invalid image was accepted")
    no_cli = bytearray(_sample())
    struct.pack_into("<II", no_cli, 0x80 + 4 + 20 + 208, 0, 0)
    try:
        validate_bytes(bytes(no_cli))
    except CliError:
        pass
    else:
        raise CliError("image without a CLI header was accepted")


def main(argv):
    args = list(argv)
    require_entry = False
    if "--self-test" in args:
        self_test()
        print("PASS CLI header self-test")
        args = [a for a in args if a != "--self-test"]
    if "--require-entry" in args:
        require_entry = True
        args = [a for a in args if a != "--require-entry"]
    if not args and "--self-test" not in argv:
        print("usage: pecheck.py [--self-test] [--require-entry] <dll>...", file=sys.stderr)
        return 2
    for path in args:
        try:
            info = validate(path, require_entry=require_entry)
        except CliError as e:
            print(f"CLI invalid {path}: {e}", file=sys.stderr)
            return 1
        major, minor = info["runtime"]
        print(
            f"CLI ok {path} machine={info['machine']:x} magic={info['magic']:x} "
            f"flags={info['flags']:x} entry={info['entry']:x} runtime={major}.{minor}"
        )
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main(sys.argv[1:]))
    except CliError as e:
        print(f"CLI invalid: {e}", file=sys.stderr)
        sys.exit(1)
