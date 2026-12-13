"""Send a bridge command and optionally poll fstatus until the run settles."""
import sys, time
sys.path.insert(0, r"F:/Workspace/DFScanSkin/forge-bot")
from fbot import bridge

def main():
    cmd = sys.argv[1] if len(sys.argv) > 1 else "ping"
    if cmd == "ping":
        print(bridge.call("ping"))
        return
    if cmd == "logs":
        print(bridge.call("fstatus").get("logs", ""))
        return
    r = bridge.call(cmd)
    print("sent:", r)
    if cmd in ("run_all", "run_forge"):
        last = ""
        idle = 0
        while True:
            time.sleep(20)
            try:
                st = bridge.call("fstatus")
            except Exception as e:
                print("poll err:", e); idle += 1
                if idle > 6: print("bridge lost"); break
                continue
            idle = 0
            logs = st.get("logs", "")
            tail = "\n".join(logs.splitlines()[-6:])
            if tail != last:
                print("----", time.strftime("%H:%M:%S"))
                print(tail)
                last = tail
            if not st.get("running"):
                print("=== RUN FINISHED ===")
                print("\n".join(logs.splitlines()[-40:]))
                break

if __name__ == "__main__":
    main()
