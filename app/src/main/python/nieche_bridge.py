
import os
import sys

_session = None

def init(native_lib_dir, data_dir):

    os.environ["NIECHE_LIB"] = os.path.join(native_lib_dir, "libnieche.so")

    os.environ["NIECHE_HOME"] = data_dir
    return check()

def check():

    try:
        import nieche
        if not nieche.selftest():
            return "核心已加载但自检没过——原生层跑不动"
        return f"Rust 核心已加载（ABI {nieche.load().nieche_abi_version()}）"
    except Exception as e:
        return f"核心加载失败: {type(e).__name__}: {e}"

def start(path, audio=False):

    global _session
    stop()
    from nieche import NiecheSession
    _session = NiecheSession(path, audio=audio).boot()
    import gamemods
    gamemods.reset()
    w, h = _session.size
    return f"{w},{h}"

def size():

    if not _session:
        return "0,0"
    w, h = _session.size
    return f"{w},{h}"

def step():

    if not _session:
        return b""
    px = _session.step()
    import gamemods
    gamemods.tick(_session)
    return px

def set_keys(mask):
    if _session:
        _session.set_keys(int(mask))

def set_touch(x, y, state):
    if _session:
        _session.set_touch(int(x), int(y), state)

def input_reply(text, ok):

    if _session:
        _session.input_reply(str(text) if ok else None)

def soft_key(side):

    if _session:
        _session.soft_key(side)

def cheat_search(width, value):

    return _session.cheat_search(int(width), int(value)) if _session else 0

def cheat_reset():
    if _session:
        _session.cheat_reset()

def cheat_results():

    if not _session:
        return ""
    return ";".join(f"{a}:{v}" for a, v in _session.cheat_results())

def cheat_write(addr, width, value):
    return bool(_session and _session.cheat_write(int(addr), int(width), int(value)))

def cheat_lock(addr, width, value, on):
    if _session:
        _session.cheat_lock(int(addr), int(width), int(value), bool(on))

def mods_kind():

    import gamemods
    return gamemods.kind(_session)

def bw_roster():

    import gamemods
    r = gamemods.roster(_session) if _session else None
    if not r:
        return ""
    return ";".join(f"{i}|{n}|{lv}|{1 if p else 0}" for i, n, lv, p in r)

def bw_set_level(idx, lv):
    import gamemods
    return gamemods.set_level(_session, int(idx), int(lv)) if _session else "没有在运行的游戏"

def bw_set_lock(on):
    import gamemods
    return gamemods.set_lock(_session, bool(on))

def bw_is_locked():
    import gamemods
    return gamemods.is_locked()

def island_points():
    import gamemods
    return gamemods.island_points(_session)

def island_set_points(v):
    import gamemods
    return gamemods.island_set_points(_session, int(v))

def events():
    return _session.take_events_json() if _session else "[]"

def selftest(path, frames=40):

    try:
        import time
        start(path, audio=False)
        n = 0
        for _ in range(frames):
            step()
        t0 = time.time()
        for _ in range(frames):
            step()
            n = _session.nonblank
        fps = frames / max(1e-6, time.time() - t0)
        w, h = _session.size
        print(f"[selftest] {path} {w}x{h}，非黑像素 {n}/{w*h}，{fps:.1f} fps")
        return f"ok {n} {fps:.1f}fps"
    except Exception as e:
        import traceback
        traceback.print_exc()
        print(f"[selftest] 失败: {type(e).__name__}: {e}")
        return f"fail {e}"
    finally:
        stop()

def stop():
    global _session
    if _session:
        _session.stop()
        _session = None
