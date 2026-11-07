from pathlib import Path
from zipfile import ZipFile, ZIP_DEFLATED
from datetime import datetime
import hashlib
import json

root = Path(__file__).resolve().parent.parent
folder = root / 'design-backups'
original = folder / 'Hyundai_Sun-original-white-20261031.zip'
excluded = {'build', '.gradle', '.kotlin', '.idea', 'design-backups', '.git'}
files = sorted(p for p in root.rglob('*') if p.is_file() and not (set(p.relative_to(root).parts) & excluded))
backup = folder / ('Hyundai_Sun-modified-design-' + datetime.now().strftime('%Y%m%d-%H%M%S') + '.zip')
hashes = {p.relative_to(root).as_posix(): hashlib.sha256(p.read_bytes()).hexdigest() for p in files}
with ZipFile(backup, 'x', ZIP_DEFLATED) as z:
    for p in files:
        z.write(p, p.relative_to(root).as_posix())
with ZipFile(backup) as z:
    assert z.testzip() is None
    assert set(z.namelist()) == set(hashes)
    for name, expected in hashes.items():
        assert hashlib.sha256(z.read(name)).hexdigest() == expected, name

with ZipFile(original) as z:
    assert z.testzip() is None
    originals = {i.filename: z.read(i) for i in z.infolist() if not i.is_dir()}
    for name in originals:
        target = (root / name).resolve()
        assert target.is_relative_to(root) and not target.is_relative_to(folder), name
    # Remove only newly introduced app/tool files; screenshots remain available.
    removed = []
    for p in files:
        name = p.relative_to(root).as_posix()
        if name not in originals and p.relative_to(root).parts[0] in {'app', 'tools'}:
            p.unlink()
            removed.append(name)
    for name, data in originals.items():
        target = root / name
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_bytes(data)
    for name, data in originals.items():
        assert (root / name).read_bytes() == data, name

report = {'main': str(root), 'restored_from': original.name, 'modified_backup': backup.name,
          'backup_files_verified': len(files), 'restored_files_verified': len(originals), 'removed_added_files': removed}
(folder / 'version-status.json').write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding='utf-8')
print(json.dumps(report, ensure_ascii=False, indent=2))
