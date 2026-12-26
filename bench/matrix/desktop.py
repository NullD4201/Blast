"""Launch only the local stage 13 play harness on a new, noninteractive desktop."""
import ctypes as ct
from ctypes import wintypes as w
from pathlib import Path
import subprocess
import sys
import uuid

u = ct.WinDLL("user32", use_last_error=True)
k = ct.WinDLL("kernel32", use_last_error=True)
u.CreateDesktopW.restype = w.HANDLE
u.GetThreadDesktop.restype = w.HANDLE
u.CloseDesktop.argtypes = [w.HANDLE]
k.CloseHandle.argtypes = [w.HANDLE]
name = "BlastTrial" + uuid.uuid4().hex
desktop = u.CreateDesktopW(name, None, None, 0, 0x1FF, None)
if not desktop:
    raise ct.WinError(ct.get_last_error())


class Startup(ct.Structure):
    _fields_ = [("cb", w.DWORD), ("reserved", w.LPWSTR), ("desktop", w.LPWSTR), ("title", w.LPWSTR),
                ("fields", w.DWORD * 8), ("show", w.WORD), ("reserved2", w.WORD),
                ("bytes", w.LPVOID), ("streams", w.HANDLE * 3)]


class Process(ct.Structure):
    _fields_ = [("process", w.HANDLE), ("thread", w.HANDLE), ("pid", w.DWORD), ("tid", w.DWORD)]


info = Startup()
info.cb = ct.sizeof(info)
info.desktop = name
process = Process()
cmd = ct.create_unicode_buffer(subprocess.list2cmdline(
    [sys.executable, "-u", str(Path(__file__).with_name("play.py")), *sys.argv[1:], name]))
try:
    if not k.CreateProcessW(sys.executable, cmd, None, None, False, subprocess.CREATE_NO_WINDOW,
                            None, None, ct.byref(info), ct.byref(process)):
        raise ct.WinError(ct.get_last_error())
    k.CloseHandle(process.thread)
    handle = w.HANDLE(process.process)
    try:
        rc = w.DWORD()
        k.WaitForSingleObject(handle, -1)
        if not k.GetExitCodeProcess(handle, ct.byref(rc)):
            raise ct.WinError(ct.get_last_error())
        sys.exit(rc.value)
    finally:
        k.CloseHandle(handle)
finally:
    u.CloseDesktop(desktop)
