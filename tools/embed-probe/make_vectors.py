"""Random unit vectors for the search timing test: raw float32 files for today's search and an SQLite
database with the same vectors as BLOBs for sqlite-vector.  make_vectors.py OUTDIR"""
import os, sqlite3, sys
import numpy as np
out = sys.argv[1]; os.makedirs(out, exist_ok=True)
SETS = [(10_000, 512), (100_000, 512), (1_000_000, 512), (10_000, 1024), (100_000, 1024)]
db = sqlite3.connect(os.path.join(out, "vectors.db")); db.execute("PRAGMA journal_mode=OFF"); db.execute("PRAGMA synchronous=OFF")
rng = np.random.default_rng(7)
for n, d in SETS:
    name = f"v{d}_{n}"
    f = open(os.path.join(out, name + ".f32"), "wb")
    db.execute(f"CREATE TABLE {name} (id INTEGER PRIMARY KEY, v BLOB)")
    for s in range(0, n, 50_000):
        m = rng.standard_normal((min(50_000, n - s), d), dtype=np.float32)
        m /= np.linalg.norm(m, axis=1, keepdims=True)
        f.write(m.astype("<f4").tobytes())
        db.executemany(f"INSERT INTO {name}(id, v) VALUES (?, ?)", ((s + i + 1, m[i].astype("<f4").tobytes()) for i in range(len(m))))
        if s == 0:
            np.save(os.path.join(out, name + "_q.npy"), m[7])
    f.close(); db.commit(); print(name, flush=True)
db.close()
