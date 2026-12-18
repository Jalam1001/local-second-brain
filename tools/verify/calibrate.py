#!/usr/bin/env python3
"""Replays Retriever.search's thresholding on raw scores from a device run and
grid-searches the thresholds.  calibrate.py SCORES_JSON QUERIES_JSON

Objective: every unrelated query returns nothing, then maximise mean recall@10
of relevant files and mean precision@5 (relevant or acceptable)."""
import itertools, json, sys

scores = json.load(open(sys.argv[1]))
queries = json.load(open(sys.argv[2]))
queries = queries if isinstance(queries, list) else queries["queries"]
ROOT = "/storage/emulated/0/LSBTest/"

def conf(s, lo, hi):
    return 0.0 if s is None else max(0.0, min(1.0, (s - lo) / (hi - lo)))

def search(raw, c):
    files = raw.get("files", [])
    cats = set(raw.get("categories") or [])
    best_vis = max([f["visual"] for f in files if f.get("visual") is not None] or [0])
    intent = raw.get("visual_intent")
    if intent is None:  # older runs: derive it the way QueryParser does
        intent = not raw.get("visual_phrase", "").startswith("a photo of ") or bool(cats & {"image", "video"})
    vlo, vhi = (c["visualLow"], c["visualHigh"]) if intent else (c["visualLowPlain"], c["visualHighPlain"])
    hits = []
    for f in files:
        if cats and f["category"] not in cats:
            continue
        sc, ev = 0.0, False
        t = conf(f.get("text"), c["textLow"], c["textHigh"])
        if t > 0: sc, ev = max(sc, t), True
        v = f.get("visual")
        if v is not None:
            vc = conf(v, vlo, vhi)
            if vc > 0 and v >= best_vis - c["visualMargin"]: sc, ev = max(sc, vc), True
        k = f.get("keyword")
        if k is not None and k >= 0.99: sc, ev = max(sc, 0.35) + 0.1, True
        if ev and sc > 0: hits.append((min(sc, 1.0), f["location"]))
    hits.sort(key=lambda h: (-h[0], h[1]))
    return [loc[len(ROOT):] if loc.startswith(ROOT) else loc for _, loc in hits]

def evaluate(c, verbose=False):
    bad_unrelated, recalls, precisions, top1 = 0, [], [], 0
    for q in queries:
        if q["id"] not in scores or q["id"].startswith("Q05") or q.get("heldout"):
            continue
        res = search(scores[q["id"]], c)
        if q.get("unrelated"):
            bad_unrelated += bool(res)
            if verbose and res: print(q["id"], "unrelated but got", res[:3])
            continue
        rel, acc = set(q.get("relevant", [])), set(q.get("acceptable", []))
        top5 = res[:5]
        precisions.append(sum(r in rel or r in acc for r in top5) / len(top5) if top5 else 0)
        recalls.append(sum(r in rel for r in res[:10]) / len(rel) if rel else 1)
        top1 += bool(res) and res[0] in rel
        if verbose: print(q["id"], f"P@5 {precisions[-1]:.2f} R@10 {recalls[-1]:.2f}", res[:5])
    n = len(recalls)
    return bad_unrelated, sum(recalls) / n, sum(precisions) / n, top1, n

current = {"textLow": 0.30, "textHigh": 0.55, "visualLow": 0.22, "visualHigh": 0.30, "visualMargin": 0.04, "visualLowPlain": 0.22, "visualHighPlain": 0.30}
print("current", current, evaluate(current, verbose=True))
best = None
for tl, th, vl, vh, vm, vp in itertools.product([0.25, 0.28, 0.30, 0.33, 0.36], [0.50, 0.55, 0.60], [0.20, 0.22, 0.24], [0.30, 0.32], [0.03, 0.04, 0.045, 0.05, 0.06], [0.26, 0.28, 0.29, 0.30, 0.32]):
    if vh <= vl: continue
    c = {"textLow": tl, "textHigh": th, "visualLow": vl, "visualHigh": vh, "visualMargin": vm, "visualLowPlain": vp, "visualHighPlain": vp + 0.06}
    bad, r, p, t1, n = evaluate(c)
    key = (-bad, round(r, 3), round(p, 3), t1, -abs(tl - 0.30) - abs(vl - 0.22) - abs(vm - 0.04) + vp / 10)
    if best is None or key > best[0]:
        best = (key, c, (bad, r, p, t1, n))
print("best", best[1], best[2])
evaluate(best[1], verbose=True)
