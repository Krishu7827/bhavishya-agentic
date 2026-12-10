"""Read / overwrite the float weights of an .onnx file without the onnx package (tiny protobuf reader).
Overwriting keeps every byte of the graph the same and only swaps weight values of identical shape."""
import numpy as np

def _varint(b, i):
    r = s = 0
    while True:
        c = b[i]; i += 1; r |= (c & 0x7F) << s; s += 7
        if c < 0x80: return r, i

def _fields(b, lo, hi):
    i = lo
    while i < hi:
        key, i = _varint(b, i); f, t = key >> 3, key & 7
        if t == 0: v, i = _varint(b, i); yield f, t, v, None
        elif t == 1: yield f, t, (i, i + 8), None; i += 8
        elif t == 5: yield f, t, (i, i + 4), None; i += 4
        elif t == 2:
            n, i = _varint(b, i); yield f, t, (i, i + n), None; i += n
        else: raise ValueError(f"wire type {t}")

def _tensors(b):
    for f, t, g, _ in _fields(b, 0, len(b)):
        if f != 7 or t != 2: continue                     # ModelProto.graph
        for f2, t2, ten, _ in _fields(b, *g):
            if f2 != 5 or t2 != 2: continue               # GraphProto.initializer
            dims, name, raw, dt = [], None, None, None
            for f3, t3, v, _ in _fields(b, *ten):
                if f3 == 1:
                    if t3 == 0: dims.append(v)
                    else:
                        j = v[0]
                        while j < v[1]: d, j = _varint(b, j); dims.append(d)
                elif f3 == 2: dt = v
                elif f3 == 8: name = bytes(b[v[0]:v[1]]).decode()
                elif f3 == 9: raw = v
            if dt == 1 and raw is not None: yield name, dims, raw

def initializers(path):
    b = open(path, "rb").read()
    return {n: np.frombuffer(b[r[0]:r[1]], "<f4").reshape(d).copy() for n, d, r in _tensors(b)}

def write_weights(src, dst, weights):
    b = bytearray(open(src, "rb").read()); done = set()
    for n, d, r in _tensors(bytes(b)):
        if n in weights:
            a = np.ascontiguousarray(weights[n], "<f4")
            assert list(a.shape) == list(d), (n, a.shape, d)
            b[r[0]:r[1]] = a.tobytes(); done.add(n)
    missing = set(weights) - done
    assert not missing, f"not in model: {missing}"
    open(dst, "wb").write(bytes(b))
