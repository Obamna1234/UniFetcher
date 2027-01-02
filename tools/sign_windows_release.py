#!/usr/bin/env python3
"""Signs the Windows installers of a release, on YOUR OWN computer. The private key never goes to GitHub.

One-time setup:   pip install cryptography
                  python sign_windows_release.py new-key  D:\\unifetcher-update.key
Every release:    python sign_windows_release.py sign     D:\\unifetcher-update.key  v0.1.12-beta.1  <SHA-256 of x64>  <SHA-256 of arm64>
                  copy the two SHA-256 values from the log of the "Release (Windows)" run
                  (step "Checksums and upload"), not from the release page;
                  then attach the file it writes (UniFetcher-update-signatures.json) to that release.
"""
import base64
import getpass
import hashlib
import json
import sys
import urllib.request

from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey

RELEASES = "https://github.com/Obamna1234/UniFetcher/releases/download/"
OUTPUT = "UniFetcher-update-signatures.json"


def message(tag, name, sha256):
    return f"unifetcher-update-v1\n{tag}\n{name}\n{sha256.lower()}".encode("utf-8")


def public_hex(key):
    return key.public_key().public_bytes(serialization.Encoding.Raw, serialization.PublicFormat.Raw).hex()


def new_key(path):
    password = getpass.getpass("Choose a password for the key: ")
    if len(password) < 12 or password != getpass.getpass("Type it again: "):
        sys.exit("The passwords must match and be at least 12 characters.")
    key = Ed25519PrivateKey.generate()
    pem = key.private_bytes(serialization.Encoding.PEM, serialization.PrivateFormat.PKCS8,
                            serialization.BestAvailableEncryption(password.encode()))
    with open(path, "xb") as f:  # never overwrites an existing key
        f.write(pem)
    print("Key saved. Keep a second copy somewhere safe, and never upload it.")
    print("PUBLIC key (safe to share, this is what goes into the app):", public_hex(key))


def sign(path, tag, expected):
    with open(path, "rb") as f:
        key = serialization.load_pem_private_key(f.read(), getpass.getpass("Key password: ").encode())
    files = {}
    for arch in ("x64", "arm64"):
        name = f"UniFetcher-{tag[1:]}-Setup-{arch}.exe"
        digest = hashlib.sha256()
        print("Checking", name, "...")
        with urllib.request.urlopen(RELEASES + tag + "/" + name, timeout=120) as response:
            for chunk in iter(lambda: response.read(1024 * 1024), b""):
                digest.update(chunk)
        if digest.hexdigest() != expected[arch].strip().lower():
            sys.exit(f"STOP: {name} on the release doesn't match the value from the build log. Nothing was signed.")
        files[name] = base64.b64encode(key.sign(message(tag, name, digest.hexdigest()))).decode("ascii")
    with open(OUTPUT, "w", encoding="utf-8") as f:
        json.dump({"tag": tag, "files": files}, f, indent=2)
    print("Wrote", OUTPUT, "- attach it to the release.")


if __name__ == "__main__":
    if len(sys.argv) == 3 and sys.argv[1] == "new-key":
        new_key(sys.argv[2])
    elif len(sys.argv) == 6 and sys.argv[1] == "sign" and sys.argv[3].startswith("v"):
        sign(sys.argv[2], sys.argv[3], {"x64": sys.argv[4], "arm64": sys.argv[5]})
    else:
        sys.exit(__doc__)
