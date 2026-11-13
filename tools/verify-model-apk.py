#!/usr/bin/env python3
"""Verify the actual APK asset boundary, including AAPT's filename handling."""
import gzip
import hashlib
import struct
import sys
import zipfile
from pathlib import Path

root = Path(__file__).resolve().parents[1]
apk = Path(sys.argv[1]) if len(sys.argv) > 1 else root / 'app/build/outputs/apk/debug/app-debug.apk'
assets = root / 'app/src/main/assets/models'
sources = root / 'app/src/main/java/com/example/hyundai_sun'
digest = hashlib.sha256()
for source in sorted(list((sources / 'model3d').glob('*.kt')) + [sources / 'cabin/VehicleGeometry.kt'], key=lambda p: p.name):
    digest.update(source.read_bytes())
revision = (assets / 'grandeur.sha256').read_bytes()
assert digest.hexdigest() == revision.decode().strip(), 'Baked model is stale; run sh tools/bake-model.sh'
payload = (assets / 'grandeur.mesh').read_bytes()
with zipfile.ZipFile(apk) as archive:
    assert 'assets/models/grandeur.bin' not in archive.namelist(), 'Stale expanded model remains in APK'
    assert archive.read('assets/models/grandeur.mesh') == payload, 'APK model differs from baked source'
    assert archive.read('assets/models/grandeur.sha256') == revision, 'APK model fingerprint differs'
header = struct.unpack('>4i', gzip.decompress(payload)[:16])
assert header[:3] == (0x47524E44, 2, 10), 'Invalid model header'
print(f'APK model verified: {header[3]} parts, {len(payload)} compressed bytes; source fingerprint matches')
sf_payload = (assets / 'santafe.mesh').read_bytes()
assert (assets / 'santafe.sha256').read_bytes() == revision, 'Santa Fe model is stale; run sh tools/bake-model.sh'
with zipfile.ZipFile(apk) as archive:
    assert archive.read('assets/models/santafe.mesh') == sf_payload, 'APK Santa Fe model differs from baked source'
sf_header = struct.unpack('>4i', gzip.decompress(sf_payload)[:16])
assert sf_header[:3] == (0x47524E44, 2, 10), 'Invalid Santa Fe model header'
print(f'APK Santa Fe model verified: {sf_header[3]} parts, {len(sf_payload)} compressed bytes')
