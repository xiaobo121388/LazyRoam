"""Behavioral smoke checks for a disposable, provisioned Android emulator only.

Run with a fresh install of LazyRoam, the emulator's mock app set to LazyRoam, and location
enabled. Does not change permissions, install, erase, or reset an application's data.
"""
import argparse
import json
import os
from pathlib import Path
import re
import subprocess
import time
import xml.etree.ElementTree as ET

PACKAGE = "app.letang.location"
MAIN = PACKAGE + "/.MainActivity"
ADB = Path(os.environ["ANDROID_HOME"]) / "platform-tools" / ("adb.exe" if os.name == "nt" else "adb")
OUT = Path(__file__).resolve().parents[1] / ".work" / "smoke"


class Emulator:
    def __init__(self, serial):
        if not re.fullmatch(r"emulator-\d+", serial):
            raise ValueError("This test uses a disposable emulator only.")
        self.serial = serial
        OUT.mkdir(parents=True, exist_ok=True)
        if self.shell("getprop", "ro.kernel.qemu") != "1":
            raise ValueError("Expected the Android Emulator.")
        size = self.shell("wm", "size")
        self.w, self.h = map(int, re.findall(r"(\d+)x(\d+)", size)[-1])

    def adb(self, *args):
        return subprocess.check_output([str(ADB), "-s", self.serial, *map(str, args)], timeout=30)

    def shell(self, *args):
        return self.adb("shell", *args).decode("utf-8", "replace").strip()

    def tree(self):
        for _ in range(3):
            dump = self.shell("uiautomator", "dump", "/data/local/tmp/letang-ui.xml")
            if "dumped" in dump:
                content = self.adb("exec-out", "cat", "/data/local/tmp/letang-ui.xml")
                return list(ET.fromstring(content).iter("node"))
            time.sleep(.6)
        raise RuntimeError("Cannot read UI")

    @staticmethod
    def text(node):
        return node.get("text") or node.get("content-desc") or ""

    def labels(self):
        return [self.text(n) for n in self.tree() if self.text(n)]

    def at(self, text, contains=False):
        ui = self.tree()
        for n in ui:
            value = self.text(n)
            if value == text or (contains and text in value):
                x,y,r,b = map(int, re.findall(r"\d+",n.get("bounds")))
                return (x+r)//2,(y+b)//2
        raise AssertionError(f"Missing {text!r}, found {[self.text(n) for n in ui if self.text(n)][:30]}")

    def tap(self, text, contains=False, wait=.52):
        self.xy(*self.at(text,contains))
        time.sleep(wait)

    def xy(self, x, y):
        self.shell("input", "tap", int(x), int(y))

    def back(self):
        self.shell("input", "keyevent", "4")
        time.sleep(.5)

    def shot(self, name):
        path = OUT / (name+".png")
        path.write_bytes(self.adb("exec-out","screencap","-p"))
        return path

    def start(self):
        print(self.shell("am","start","-W","-n",MAIN),flush=True)
        time.sleep(.9)

    def providers(self):
        location = self.shell("dumpsys","location")
        return set(re.findall(r"^\s*(network|gps) provider \[mock\]",location,re.M))

    def current_sample(self):
        lines = self.shell("dumpsys","location").splitlines()
        for line in lines:
            if "last mock location=Location[gps" in line:
                return line.strip()
        for line in lines:
            if "last location=Location[gps" in line and " mock]" in line:
                return line.strip()
        return ""

    def stop(self, y=None):
        if y is None:
            self.tap("停止模拟",wait=1.3)
        else:
            self.xy(self.w*.73,y)
            time.sleep(1.3)
        assert not self.providers(), "Test provider still present"
        assert "isForeground=true" not in self.shell("dumpsys","activity","services",PACKAGE)
        print("PASS stop: no test providers or foreground service", flush=True)

    def stick_sample(self):
        line = self.current_sample()
        match = re.search(
            r"Location\[gps\s+([-0-9.]+),\s*([-0-9.]+).*?vel=([-0-9.]+)\s+bear=([-0-9.]+)", line
        )
        assert match, f"No simulated GPS sample with velocity and bearing: {line}"
        return tuple(map(float, match.groups()))

    def movement_lock(self):
        """Use default speed/interval and a portrait device without the floating pad permission."""
        self.start()
        assert not self.providers(), "Stop simulation before running the lock test"
        self.tap("摇杆")
        self.tap("移动锁定")
        lock_x, _ = self.at("解除锁定")
        start_x, action_y = self.at("开始模拟")
        density = int(re.findall(r"(\d+)", self.shell("wm", "density"))[-1]) / 160
        # The timer updates the UI continuously. Do not wait for UiAutomator idle during motion.
        x = self.w // 2
        y = round(action_y - 106 * density)
        lock_y = round(y - 154 * density)
        reach = round(58 * density)

        def move(dx, dy):
            self.shell("input", "swipe", x, y, x + dx, y + dy, 260)
            time.sleep(.55)
            return self.stick_sample()

        def stationary():
            time.sleep(.6)
            a = self.stick_sample()
            time.sleep(1.3)
            b = self.stick_sample()
            assert a[:2] == b[:2] and a[2] == b[2] == 0, (a, b)

        self.xy(start_x, action_y)
        try:
            time.sleep(1.5)
            assert self.stick_sample()[2] == 0
            a = move(reach, 0)
            time.sleep(2.1)
            b = self.stick_sample()
            assert a[1] < b[1] and a[2] == b[2] == 3 and abs(b[3] - 90) < 2, (a, b)
            print("PASS lock keeps moving east after release", a, b, flush=True)
            self.shot(self.serial + "-movement-lock")
            # Redirect to north at partial speed. Changing direction does not require unlocking.
            c = move(0, -round(reach * .4))
            self.shell("input", "keyevent", "3")
            time.sleep(2.1)
            d = self.stick_sample()
            assert 0 < c[2] < 3 and c[2] == d[2] and c[0] < d[0], (c, d)
            assert min(d[3], 360 - d[3]) < 2, d
            print("PASS retarget and partial speed in background", c, d, flush=True)
            self.start()
            self.xy(self.w * .25, action_y)
            stationary()
            self.xy(self.w * .25, action_y)
            time.sleep(1.4)
            assert self.stick_sample()[2:] == d[2:]
            self.xy(x, y)
            stationary()
            assert move(-reach, 0)[2] == 3
            self.xy(lock_x, lock_y)
            stationary()
            assert move(reach, 0)[2] == 0
            print("PASS pause/resume, center brake, unlock and free release", flush=True)
            self.xy(lock_x, lock_y)
            time.sleep(.6)
            assert move(reach, 0)[2] == 3
        finally:
            self.stop(action_y)
        assert "移动锁定" in self.labels(), "Lock persisted after stop"
        self.tap("开始模拟", wait=1.6)
        try:
            assert move(reach, 0)[2] == 0
            stationary()
        finally:
            self.stop(action_y)
        print("PASS next session starts unlocked", flush=True)

    def motion(self):
        self.start()
        if "停止模拟" in self.labels():
            self.stop()
        self.tap("定点")
        self.tap("开始模拟",wait=2)
        assert "gps" in self.providers() and "mock" in self.current_sample()
        print("PASS fixed", self.current_sample(), flush=True)
        self.shot(f"{self.serial}-fixed")
        self.stop()
        self.tap("路线")
        for x,y in [(.25,.30),(.50,.36),(.66,.275)]:
            self.xy(self.w*x, self.h*y)
            time.sleep(.65)
        print("Editing",self.labels()[-19:],flush=True)
        self.shot(f"{self.serial}-route-edit")
        # Continuous timers can prevent UiAutomator's idle wait. Both action rows share the
        # same bottom inset, so capture the row before playback and assert via the OS.
        x,action_y=self.at("开始回放")
        self.xy(x,action_y)
        time.sleep(2)
        a=self.current_sample()
        assert "gps" in self.providers()
        self.xy(self.w*.25,action_y)
        time.sleep(1.5)
        paused=self.current_sample()
        assert "vel=0" in paused
        self.shot(f"{self.serial}-route-paused")
        self.xy(self.w*.25,action_y)
        time.sleep(1)
        self.shell("input","keyevent","3")
        time.sleep(3)
        b=self.current_sample()
        assert "gps" in self.providers() and "vel=0.0 " not in b
        assert a.split(" hAcc")[0] != b.split(" hAcc")[0], (a,b)
        print("PASS route, pause, resume, background", a, paused, b, flush=True)
        self.start()
        self.shot(f"{self.serial}-route-running")
        self.stop(action_y)
        self.tap("摇杆")
        x,action_y=self.at("开始模拟")
        self.xy(x,action_y)
        time.sleep(1.8)
        density=int(re.findall(r"(\d+)",self.shell("wm","density"))[-1])/160
        x,y=self.w//2,round(action_y-106*density)
        a=self.current_sample()
        self.shell("input","swipe",x,y,x+int(self.w*.14),y,2200)
        time.sleep(1.6)
        b=self.current_sample()
        assert "vel=0" in b and a.split(" hAcc")[0] != b.split(" hAcc")[0], (a,b)
        print("PASS joystick movement and release",a,b,flush=True)
        self.shot(f"{self.serial}-joystick")
        self.stop(action_y)
        self.tap("定点")
        self.tap("收藏与历史")
        self.tap("历史")
        print("History",self.labels()[:22],flush=True)
        self.shot(f"{self.serial}-history")
        self.back()

    def recovery(self):
        self.start()
        self.tap("定点")
        self.tap("开始模拟",wait=2)
        assert "gps" in self.providers()
        self.shell("am","force-stop",PACKAGE)
        time.sleep(.9)
        print("After force-stop:", sorted(self.providers()))
        self.start()
        time.sleep(1.2)
        assert not self.providers(), "Stale provider after restart"
        assert "开始模拟" in self.labels()
        print("PASS restart recovered idle state")

    def profile(self):
        """Compare runs on the same AVD, with the same map data, zoom, and display settings."""
        if self.providers() or "isForeground=true" in self.shell("dumpsys", "activity", "services", PACKAGE):
            raise RuntimeError("Stop the running simulation before measuring cold launches.")
        report = {
            "device": self.serial,
            "api": self.shell("getprop", "ro.build.version.sdk"),
            "pages": self.shell("getconf", "PAGE_SIZE"),
            "cold": [],
        }
        for _ in range(4):
            status = self.shell("am", "start", "-S", "-W", "-n", MAIN)
            duration = re.search(r"TotalTime: (\d+)", status)
            if duration is None or "Status: ok" not in status:
                raise RuntimeError("Cold launch did not return a valid time")
            report["cold"].append(int(duration[1]))
            time.sleep(2.4)
        time.sleep(3)
        self.shot("home-" + self.serial.removeprefix("emulator-"))
        report["home_labels"] = self.labels()[:10]
        self.shell("dumpsys", "gfxinfo", PACKAGE, "reset")
        a = (int(.27 * self.w), int(.30 * self.h))
        b = (int(.57 * self.w), int(.40 * self.h))
        for _ in range(4):
            self.shell("input", "swipe", *a, *b, 600)
            self.shell("input", "swipe", *b, *a, 600)
        time.sleep(1)
        stats = self.shell("dumpsys", "gfxinfo", PACKAGE, "framestats")
        report["frames"] = [
            line.strip() for line in stats.splitlines()
            if any(k in line for k in ("Total frames", "Janky frames:", "th percentile:"))
        ][:6]
        memory = self.shell("dumpsys", "meminfo", PACKAGE)
        report["memory"] = [
            line.strip() for line in memory.splitlines() if "TOTAL PSS:" in line or "TOTAL:" in line
        ][:2]
        report["idleProviders"] = sorted(self.providers())
        output = OUT / ("profile-" + self.serial.removeprefix("emulator-") + ".json")
        output.write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
        print(output)

if __name__ == "__main__":
    parser=argparse.ArgumentParser()
    parser.add_argument("serial")
    parser.add_argument("action",choices=["motion","labels","recovery","profile","lock"])
    args=parser.parse_args()
    device=Emulator(args.serial)
    if args.action=="motion":
        device.motion()
    elif args.action=="recovery":
        device.recovery()
    elif args.action=="profile":
        device.profile()
    elif args.action=="lock":
        device.movement_lock()
    else:
        print(device.labels())
