"""Companion PC endpoint for the app's bounded UDP speed test (Python 3)."""

import argparse
import hmac
import secrets
import select
import socket
import struct
import time


PACKET_BYTES = 1200
HEADER = struct.Struct("!16sIq")
NS = 1_000_000_000
MAX_CATCH_UP_NS = 20_000_000


def read_command(reader):
    line = reader.readline(256)
    if not line.endswith(b"\n"):
        raise OSError("Incomplete control message")
    return line.split()


def send_line(control, line):
    control.sendall(line + b"\n")


def register_udp(control, reader, udp, cookie):
    peer = None
    challenge = secrets.token_bytes(16)
    deadline = time.monotonic() + 5
    while (remaining := deadline - time.monotonic()) > 0:
        ready = select.select([udp, control], [], [], remaining)[0]
        if control in ready:
            # Require proof that the authenticated TCP client received the UDP reply.
            proof = read_command(reader)
            if (peer is not None and len(proof) == 2 and proof[0] == b"READY"
                    and hmac.compare_digest(proof[1], challenge.hex().encode())):
                return peer
            raise OSError("Invalid UDP confirmation")
        if udp in ready:
            packet, address = udp.recvfrom(65535)
            if packet == cookie and (peer is None or peer == address):
                peer = address
                udp.sendto(challenge, peer)
    raise OSError("UDP registration timed out")


def receive_upload(control, reader, udp, peer, cookie, seconds, limit):
    seen = set()
    jitter = 0.0
    last_transit = None
    sent = None
    deadline = time.monotonic() + seconds + 2
    while (remaining := deadline - time.monotonic()) > 0:
        inputs = [udp, control] if sent is None else [udp]
        ready = select.select(inputs, [], [], remaining)[0]
        if control in ready:
            command = read_command(reader)
            if len(command) != 2 or command[0] != b"SENT":
                raise OSError("Expected sender packet count")
            sent = int(command[1])
            if not 1 <= sent <= limit:
                raise OSError("Invalid sender packet count")
            deadline = min(deadline, time.monotonic() + 0.75)
        if udp in ready:
            packet, address = udp.recvfrom(65535)
            arrival = time.monotonic_ns()
            if address != peer or len(packet) != PACKET_BYTES:
                continue
            stamp, sequence, sent_at = HEADER.unpack_from(packet)
            if stamp != cookie or sequence >= limit or sequence in seen or not 0 <= sent_at < seconds * NS:
                continue
            seen.add(sequence)
            transit = arrival - sent_at
            if last_transit is not None:
                jitter += (abs(transit - last_transit) - jitter) / 16
            last_transit = transit
    if sent is None or (seen and max(seen) >= sent):
        raise OSError("Missing or inconsistent sender packet count")
    send_line(control, f"RESULT {len(seen)} {int(jitter) if len(seen) > 1 else -1}".encode())


def send_download(control, udp, peer, cookie, kbps, seconds, limit):
    packet = bytearray(PACKET_BYTES)
    spacing = (PACKET_BYTES * 8 * NS + kbps * 1000 - 1) // (kbps * 1000)
    start = next_send = time.monotonic_ns()
    deadline = start + seconds * NS
    sent = 0
    while sent < limit and next_send < deadline:
        if select.select([control], [], [], max(0, next_send - time.monotonic_ns()) / NS)[0]:
            return  # The client closed or cancelled the test.
        now = time.monotonic_ns()
        if now >= deadline:
            break
        HEADER.pack_into(packet, 0, cookie, sent, now - start)
        udp.sendto(packet, peer)
        sent += 1
        # Preserve the requested average despite Windows' coarser select timer.
        next_send = max(next_send + spacing, now - MAX_CATCH_UP_NS)
    send_line(control, f"SENT {sent}".encode())


def handle_test(control, udp, key):
    control.settimeout(5)
    with control.makefile("rb", buffering=0) as reader:
        request = read_command(reader)
        if len(request) != 5 or request[0] != b"EVK1" or not hmac.compare_digest(request[1], key):
            send_line(control, b"ERROR AUTH")
            return
        direction = request[2]
        kbps, seconds = map(int, request[3:])
        if direction not in (b"U", b"D") or not 100 <= kbps <= 50_000 or not 1 <= seconds <= 60:
            send_line(control, b"ERROR LIMIT")
            return
        limit = kbps * 1000 * seconds // (PACKET_BYTES * 8)
        cookie = secrets.token_bytes(16)
        send_line(control, b"COOKIE " + cookie.hex().encode())
        peer = register_udp(control, reader, udp, cookie)
        send_line(control, b"GO")
        if direction == b"U":
            receive_upload(control, reader, udp, peer, cookie, seconds, limit)
        else:
            send_download(control, udp, peer, cookie, kbps, seconds, limit)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--bind", default="127.0.0.1", help="PC IPv4 address reachable by your phone")
    parser.add_argument("--port", type=int, default=5202, help="Same port for TCP and UDP")
    args = parser.parse_args()
    key = secrets.token_hex(16).encode()
    with socket.socket() as listener, socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as udp:
        listener.bind((args.bind, args.port))
        udp.bind(listener.getsockname())
        listener.listen(1)
        udp.setsockopt(socket.SOL_SOCKET, socket.SO_RCVBUF, 512 * 1024)
        print(f"Listening on {args.bind}:{listener.getsockname()[1]} (TCP + UDP)", flush=True)
        print(f"App pairing key: {key.decode()}", flush=True)
        while True:  # One test at a time to avoid competing measurement traffic.
            control, _ = listener.accept()
            with control:
                try:
                    handle_test(control, udp, key)
                except (OSError, ValueError) as error:
                    print(f"Test ended: {error}", flush=True)


if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        pass
