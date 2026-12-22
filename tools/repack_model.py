#!/usr/bin/env python3
"""Store the 1x1 convolution kernels of a Parakeet GGUF as Q8_0.

The published quantized files keep these kernels as F16 because of their
[1, in, out] shape, and transcribe.cpp converts them again when it loads the
model on a CPU. Written as 2-D [in, out] Q8_0 tensors they are smaller and are
used straight from the file, so the app needs far less memory. Every other
tensor is copied byte for byte.

    repack_model.py input.gguf output.gguf
"""
import struct
import sys

import numpy as np

F16, Q8_0 = 1, 8
BLOCK = 32
STRING, ARRAY = 8, 9
SCALAR_SIZE = {0: 1, 1: 1, 2: 2, 3: 2, 4: 4, 5: 4, 6: 4, 7: 1, 10: 8, 11: 8, 12: 8}
KERNELS = (".conv.pointwise1.weight", ".conv.pointwise2.weight")


class Reader:
    def __init__(self, data):
        self.data, self.pos = data, 0

    def take(self, n):
        self.pos += n
        return self.data[self.pos - n:self.pos]

    def num(self, fmt):
        return struct.unpack("<" + fmt, self.take(struct.calcsize(fmt)))[0]

    def string(self):
        return bytes(self.take(self.num("Q")))

    def skip_value(self, kind):
        if kind == STRING:
            self.string()
        elif kind == ARRAY:
            item, count = self.num("I"), self.num("Q")
            if item in SCALAR_SIZE:
                self.take(SCALAR_SIZE[item] * count)
            else:
                for _ in range(count):
                    self.skip_value(item)
        else:
            self.take(SCALAR_SIZE[kind])


def quantize_q8_0(values):
    """Same result as ggml's quantize_row_q8_0_ref."""
    x = values.astype(np.float32).reshape(-1, BLOCK)
    scale = np.abs(x).max(axis=1) / np.float32(127)
    inverse = np.divide(np.float32(1), scale, out=np.zeros_like(scale), where=scale != 0)
    scaled = x * inverse[:, None]
    rounded = np.trunc(scaled + np.copysign(np.float32(0.5), scaled)).astype(np.int8)
    out = np.empty(len(x), dtype=[("d", "<f2"), ("q", "i1", BLOCK)])
    out["d"], out["q"] = scale.astype(np.float16), rounded
    return out.tobytes()


def main(source, target):
    data = memoryview(np.memmap(source, dtype=np.uint8, mode="r"))
    r = Reader(data)
    if bytes(r.take(4)) != b"GGUF" or r.num("I") != 3:
        sys.exit("not a GGUF v3 file")
    n_tensors, n_kv = r.num("Q"), r.num("Q")
    kv_start, alignment = r.pos, 32
    for _ in range(n_kv):
        key, kind = r.string(), r.num("I")
        at = r.pos
        r.skip_value(kind)
        if key == b"general.alignment":
            alignment = struct.unpack("<I", data[at:at + 4])[0]
    kv = bytes(data[kv_start:r.pos])
    tensors = []
    for _ in range(n_tensors):
        name = r.string()
        dims = [r.num("Q") for _ in range(r.num("I"))]
        tensors.append((name, dims, r.num("I"), r.num("Q")))
    pad = lambda n: -n % alignment
    base = r.pos + pad(r.pos)
    end = len(data) - base
    order = sorted(range(n_tensors), key=lambda i: tensors[i][3])
    limit = {i: tensors[j][3] for i, j in zip(order, order[1:])}

    infos, blobs, offset, converted = [], [], 0, 0
    for i in order:
        name, dims, kind, start = tensors[i]
        blob = data[base + start:base + limit.get(i, end)]
        if name.decode().endswith(KERNELS) and kind == F16 and len(dims) == 3 and dims[0] == 1:
            count = dims[1] * dims[2]
            blob = quantize_q8_0(np.frombuffer(blob, dtype="<f2", count=count))
            dims, kind, converted = dims[1:], Q8_0, converted + 1
        infos.append(struct.pack("<Q", len(name)) + name + struct.pack(f"<I{len(dims)}QIQ", len(dims), *dims, kind, offset))
        blobs.append(blob)
        offset += len(blob) + pad(len(blob))
    if not converted:
        sys.exit("no F16 convolution kernels found: wrong input file?")
    with open(target, "wb") as out:
        out.write(b"GGUF" + struct.pack("<IQQ", 3, n_tensors, n_kv) + kv + b"".join(infos))
        out.write(bytes(pad(out.tell())))
        for blob in blobs:
            out.write(blob)
            out.write(bytes(pad(len(blob))))
    print(f"converted {converted} tensors")


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    main(*sys.argv[1:])
