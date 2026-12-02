#!/usr/bin/env python3
"""A pretend network receipt printer on raw TCP (port 9100), for trying the library's network path without one.

It answers DLE EOT status requests like an ESC/POS printer and prints each receipt to the terminal as text.
From the Android emulator, the host machine is 10.0.2.2: add a network printer with that address in the example.

    python3 scripts/fake_printer.py              # listen on 127.0.0.1:9100
    python3 scripts/fake_printer.py --paper-out  # report "out of paper", so printing fails with E_PAPER_OUT
    python3 scripts/fake_printer.py --save out/  # also keep each job's raw bytes

Only the commands the library sends are understood; anything else is shown as <0xNN>.
"""
import argparse
import os
import socket
import sys
import time

ESC, GS, DLE, LF = 0x1B, 0x1D, 0x10, 0x0A
OK, PAPER_OUT = 0x12, {1: 0x1A, 2: 0x32, 4: 0x7E}


def render(data: bytes, width: int) -> list[str]:
    """Rebuilds the printed lines: alignment and large text are applied, other styles are marked."""
    lines, text = [], []
    align, large, bold = 0, False, False
    i = 0

    def flush():
        line = "".join(text)
        shown = line if not large else " ".join(line)
        if bold:
            shown = shown.upper()
        lines.append(shown.center(width) if align == 1 else shown.rjust(width) if align == 2 else shown)
        text.clear()

    while i < len(data):
        b = data[i]
        if b == LF:
            flush()
            i += 1
        elif b == ESC and i + 1 < len(data):
            cmd = chr(data[i + 1])
            if cmd == "@":
                align, large, bold = 0, False, False
                i += 2
            elif cmd == "a":
                align = data[i + 2]
                i += 3
            elif cmd == "E":
                bold = data[i + 2] == 1
                i += 3
            elif cmd in "-d":
                if cmd == "d":
                    lines.extend([""] * data[i + 2])
                i += 3
            elif cmd == "p":
                lines.append("[cash drawer kicked]".center(width))
                i += 5
            else:
                text.append(f"<ESC {cmd}>")
                i += 2
        elif b == GS and i + 1 < len(data):
            cmd = chr(data[i + 1])
            if cmd == "!":
                large = data[i + 2] != 0
                i += 3
            elif cmd in "hwH":
                i += 3
            elif cmd == "V":
                lines.append("-" * width + "  (cut)")
                i += 4 if data[i + 2] >= 65 else 3
            elif cmd == "k":
                n = data[i + 3]
                code = data[i + 4 : i + 4 + n].decode("ascii", "replace").removeprefix("{B")
                lines.append(f"||| {code} |||".center(width))
                i += 4 + n
            elif cmd == "(" and data[i + 2] == ord("k"):
                n = data[i + 3] | (data[i + 4] << 8)
                body = data[i + 5 : i + 5 + n]
                if len(body) > 3 and body[1] == 80:
                    lines.append(f"[QR {body[3:].decode('utf-8', 'replace')}]".center(width))
                i += 5 + n
            else:
                text.append(f"<GS {cmd}>")
                i += 2
        else:
            text.append(chr(b) if 0x20 <= b < 0x7F else f"<0x{b:02X}>")
            i += 1
    if text:
        flush()
    return lines


def serve(args):
    with socket.create_server((args.host, args.port), reuse_port=False) as server:
        print(f"Fake printer listening on {args.host}:{args.port}" + (" (out of paper)" if args.paper_out else ""))
        job = 0
        while True:
            conn, peer = server.accept()
            with conn:
                data = bytearray()
                conn.settimeout(10)
                try:
                    while chunk := conn.recv(4096):
                        data.extend(chunk)
                        # Answer status requests as soon as they arrive; the client waits for them.
                        while (at := data.find(bytes([DLE, 0x04]))) >= 0 and at + 2 < len(data):
                            n = data[at + 2]
                            conn.sendall(bytes([PAPER_OUT.get(n, OK) if args.paper_out else OK]))
                            del data[at : at + 3]
                except socket.timeout:
                    pass
            if not data or args.paper_out:
                continue
            job += 1
            print(f"\n=== job {job} from {peer[0]}: {len(data)} bytes ===")
            print("\n".join(render(bytes(data), args.columns)))
            if args.save:
                os.makedirs(args.save, exist_ok=True)
                path = os.path.join(args.save, f"job-{job}-{int(time.time())}.bin")
                with open(path, "wb") as f:
                    f.write(data)
                print(f"(saved {path})")


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--host", default="127.0.0.1")
    parser.add_argument("--port", type=int, default=9100)
    parser.add_argument("--columns", type=int, default=48)
    parser.add_argument("--paper-out", action="store_true")
    parser.add_argument("--save", metavar="DIR")
    sys.stdout.reconfigure(line_buffering=True)  # show each receipt at once, even when piped
    try:
        serve(parser.parse_args())
    except KeyboardInterrupt:
        sys.exit(0)


if __name__ == "__main__":
    main()
