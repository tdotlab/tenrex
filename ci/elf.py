"""The few things the build needs to know about an ELF file's dynamic section."""
import struct

# Libraries Android gives every app.
ANDROID = {
    "libc.so", "libm.so", "libdl.so", "liblog.so", "libz.so", "libandroid.so", "libEGL.so",
    "libGLESv1_CM.so", "libGLESv2.so", "libGLESv3.so", "libjnigraphics.so", "libmediandk.so",
    "libOpenSLES.so", "libaaudio.so", "libvulkan.so", "libstdc++.so", "ld-android.so",
}


class Elf:
    """needed: sonames; runpath: text; runpath_at: where in the file its text starts."""

    def __init__(self, data):
        if data[:4] != b"\x7fELF":
            raise ValueError("not an ELF file")
        wide = data[4] == 2
        if wide:
            (phoff,), (phsize, phnum) = struct.unpack_from("<Q", data, 32), struct.unpack_from("<HH", data, 54)
        else:
            (phoff,), (phsize, phnum) = struct.unpack_from("<I", data, 28), struct.unpack_from("<HH", data, 42)
        loads, dynamic = [], None
        for i in range(phnum):
            at = phoff + i * phsize
            if wide:
                kind, _, off, addr, _, size = struct.unpack_from("<IIQQQQ", data, at)
            else:
                kind, off, addr, _, size = struct.unpack_from("<IIIII", data, at)
            if kind == 1:
                loads.append((addr, off, size))
            elif kind == 2:
                dynamic = (off, size)
        self.needed, self.runpath, self.runpath_at, self.soname = [], None, None, None
        if dynamic is None:
            return
        entries, step = [], 16 if wide else 8
        for at in range(dynamic[0], dynamic[0] + dynamic[1], step):
            tag, value = struct.unpack_from("<qQ" if wide else "<iI", data, at)
            if tag == 0:
                break
            entries.append((tag, value))
        strings = next((v for t, v in entries if t == 5), None)
        if strings is None:
            return
        table = next(off + strings - addr for addr, off, size in loads if addr <= strings < addr + size)

        def text(value):
            return data[table + value:data.index(b"\0", table + value)].decode()

        self.needed = [text(v) for t, v in entries if t == 1]
        self.soname = next((text(v) for t, v in entries if t == 14), None)
        for tag, value in entries:
            if tag in (15, 29):  # DT_RPATH, DT_RUNPATH
                self.runpath, self.runpath_at = text(value), table + value


def set_runpath(data, new):
    """The same file looking for its libraries in new, which must fit in the old path's place."""
    elf, new = Elf(data), new.encode()
    if elf.runpath is None:
        raise ValueError("no runpath to replace")
    old = elf.runpath.encode()
    if len(new) > len(old):
        raise ValueError("%r is longer than %r" % (new, old))
    at = elf.runpath_at
    out = data[:at] + new + bytes(len(old) - len(new)) + data[at + len(old):]
    after = Elf(out)
    # The linker lets strings share their ends: make sure nothing else used this one's.
    if (after.needed, after.soname, after.runpath) != (elf.needed, elf.soname, new.decode()):
        raise ValueError("the runpath's text is shared with another name")
    return out
