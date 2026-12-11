#!/usr/bin/env python3
"""Download the furniture models the app offers and prepare them as app assets.

The models are CC0 (public domain) from Poly Haven, https://polyhaven.com/license. Each file is
checked against the MD5 that Poly Haven publishes. For each model this writes to
app/src/main/assets/models/furniture/:
  <id>.glb   the 1k-texture model in one file, in metres, with its origin on the floor at the
             centre of its footprint
  <id>.png   a catalogue picture drawn from the model
and prints its measured size (width x depth x height), to copy into FurnitureCatalog.kt.

Needs ffmpeg. Usage: tools/fetch-furniture.py [id...]   (all models when none are named)
"""

import hashlib
import json
import math
import struct
import subprocess
import sys
import urllib.request
from pathlib import Path

MODELS = [
    "sofa_02", "sofa_03", "mid_century_lounge_chair", "modern_arm_chair_01", "dining_chair_02",
    "wooden_table_02", "modern_coffee_table_01", "side_table_01", "modern_wooden_cabinet",
    "wooden_display_shelves_01", "GothicBed_01", "potted_plant_02",
]
OUT = Path(__file__).resolve().parent.parent / "app/src/main/assets/models/furniture"
PICTURE_PIXELS = 192
SUPERSAMPLING = 2


def fetch(url: str, md5: str | None = None) -> bytes:
    request = urllib.request.Request(url, headers={"User-Agent": "model-fetch/1.0"})
    with urllib.request.urlopen(request, timeout=60) as response:
        data = response.read()
    if md5 is not None and hashlib.md5(data).hexdigest() != md5:
        sys.exit(f"MD5 mismatch: {url}")
    return data


def multiply(a, b):
    """Product of two column-major 4x4 matrices."""
    return [sum(a[k * 4 + r] * b[c * 4 + k] for k in range(4)) for c in range(4) for r in range(4)]


def node_matrix(node):
    if "matrix" in node:
        return node["matrix"]
    tx, ty, tz = node.get("translation", (0, 0, 0))
    x, y, z, w = node.get("rotation", (0, 0, 0, 1))
    sx, sy, sz = node.get("scale", (1, 1, 1))
    return [
        (1 - 2 * (y * y + z * z)) * sx, 2 * (x * y + z * w) * sx, 2 * (x * z - y * w) * sx, 0,
        2 * (x * y - z * w) * sy, (1 - 2 * (x * x + z * z)) * sy, 2 * (y * z + x * w) * sy, 0,
        2 * (x * z + y * w) * sz, 2 * (y * z - x * w) * sz, (1 - 2 * (x * x + y * y)) * sz, 0,
        tx, ty, tz, 1,
    ]


def read_accessor(gltf, binary, index):
    accessor = gltf["accessors"][index]
    view = gltf["bufferViews"][accessor["bufferView"]]
    parts = {"SCALAR": 1, "VEC2": 2, "VEC3": 3, "VEC4": 4}[accessor["type"]]
    kind = {5121: "B", 5123: "H", 5125: "I", 5126: "f"}[accessor["componentType"]]
    size = struct.calcsize(kind) * parts
    stride = view.get("byteStride", size)
    start = view.get("byteOffset", 0) + accessor.get("byteOffset", 0)
    return [struct.unpack_from(f"<{parts}{kind}", binary, start + i * stride) for i in range(accessor["count"])]


def triangles(gltf, binary):
    """Every triangle as (corners in model space, texture coordinates, material index)."""
    found = []

    def visit(index, parent):
        node = gltf["nodes"][index]
        m = multiply(parent, node_matrix(node))
        if "mesh" in node:
            for primitive in gltf["meshes"][node["mesh"]]["primitives"]:
                points = [
                    tuple(m[r] * x + m[4 + r] * y + m[8 + r] * z + m[12 + r] for r in range(3))
                    for x, y, z in read_accessor(gltf, binary, primitive["attributes"]["POSITION"])
                ]
                uvs = read_accessor(gltf, binary, primitive["attributes"]["TEXCOORD_0"])
                order = [i for (i,) in read_accessor(gltf, binary, primitive["indices"])]
                for t in range(0, len(order), 3):
                    abc = order[t:t + 3]
                    found.append(([points[i] for i in abc], [uvs[i] for i in abc], primitive.get("material", 0)))
        for child in node.get("children", []):
            visit(child, m)

    identity = [1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1]
    for root in gltf["scenes"][gltf.get("scene", 0)]["nodes"]:
        visit(root, identity)
    return found


def pack_glb(gltf, binary, images):
    """One .glb holding the geometry and the [images] (bytes by glTF image index)."""
    binary = bytearray(binary)
    for index, data in images.items():
        binary += b"\0" * (-len(binary) % 4)
        gltf["bufferViews"].append({"buffer": 0, "byteOffset": len(binary), "byteLength": len(data)})
        image = gltf["images"][index]
        image["bufferView"] = len(gltf["bufferViews"]) - 1
        image["mimeType"] = "image/png" if data[:4] == b"\x89PNG" else "image/jpeg"
        image.pop("uri")
        binary += data
    binary += b"\0" * (-len(binary) % 4)
    gltf["buffers"] = [{"byteLength": len(binary)}]
    text = json.dumps(gltf, separators=(",", ":")).encode()
    text += b" " * (-len(text) % 4)
    body = struct.pack("<I4s", len(text), b"JSON") + text + struct.pack("<I4s", len(binary), b"BIN\0") + binary
    return struct.pack("<4sII", b"glTF", 2, 12 + len(body)) + body


def decode_rgba(data: bytes, size: int) -> bytes:
    command = ["ffmpeg", "-v", "error", "-i", "pipe:0", "-vf", f"scale={size}:{size}", "-pix_fmt", "rgba", "-f", "rawvideo", "pipe:1"]
    return subprocess.run(command, input=data, capture_output=True, check=True).stdout


def draw_picture(tris, gltf, images, low, high, path: Path):
    """A small orthographic view from the front right and above, with simple shading."""
    size, texels = PICTURE_PIXELS * SUPERSAMPLING, 512
    textures = {}
    for i, material in enumerate(gltf["materials"]):
        texture = material.get("pbrMetallicRoughness", {}).get("baseColorTexture")
        if texture:
            textures[i] = decode_rgba(images[gltf["textures"][texture["index"]]["source"]], texels)
    yaw, pitch = math.radians(32), math.radians(20)
    cy, sy, cp, sp = math.cos(yaw), math.sin(yaw), math.cos(pitch), math.sin(pitch)
    centre = [(a + b) / 2 for a, b in zip(low, high)]

    def project(p):
        x, y, z = (p[i] - centre[i] for i in range(3))
        x, z = x * cy - z * sy, x * sy + z * cy
        return x, y * cp - z * sp, y * sp + z * cp

    corners = [project((x, y, z)) for x in (low[0], high[0]) for y in (low[1], high[1]) for z in (low[2], high[2])]
    scale = size * 0.47 / max(max(abs(c[0]), abs(c[1])) for c in corners)
    nearest = [-1e9] * (size * size)
    pixels = bytearray(size * size * 4)
    for points, uvs, material in tris:
        (ax, ay, az), (bx, by, bz), (cx, cy2, cz) = (project(p) for p in points)
        nx = (by - ay) * (cz - az) - (bz - az) * (cy2 - ay)
        ny = (bz - az) * (cx - ax) - (bx - ax) * (cz - az)
        nz = (bx - ax) * (cy2 - ay) - (by - ay) * (cx - ax)
        length = math.sqrt(nx * nx + ny * ny + nz * nz)
        if length == 0 or nz == 0:
            continue
        light = 0.55 + 0.75 * max(0.0, (0.35 * nx + 0.75 * ny + 0.55 * nz) / length * (1 if nz > 0 else -1))
        ax, bx, cx = (size / 2 + v * scale for v in (ax, bx, cx))
        ay, by, cy2 = (size / 2 - v * scale for v in (ay, by, cy2))
        area = (bx - ax) * (cy2 - ay) - (by - ay) * (cx - ax)
        if area == 0:
            continue
        texture = textures.get(material)
        for y in range(max(0, int(min(ay, by, cy2))), min(size - 1, int(max(ay, by, cy2)) + 1) + 1):
            for x in range(max(0, int(min(ax, bx, cx))), min(size - 1, int(max(ax, bx, cx)) + 1) + 1):
                px, py = x + 0.5, y + 0.5
                wb = ((px - ax) * (cy2 - ay) - (py - ay) * (cx - ax)) / area
                wc = ((bx - ax) * (py - ay) - (by - ay) * (px - ax)) / area
                wa = 1 - wb - wc
                if wa < 0 or wb < 0 or wc < 0:
                    continue
                depth = wa * az + wb * bz + wc * cz
                at = y * size + x
                if depth <= nearest[at]:
                    continue
                colour = (200, 200, 200, 255)
                if texture:
                    u = int((wa * uvs[0][0] + wb * uvs[1][0] + wc * uvs[2][0]) * texels) % texels
                    v = int((wa * uvs[0][1] + wb * uvs[1][1] + wc * uvs[2][1]) * texels) % texels
                    colour = texture[(v * texels + u) * 4:(v * texels + u) * 4 + 4]
                    if colour[3] < 128:
                        continue
                nearest[at] = depth
                pixels[at * 4:at * 4 + 4] = bytes([min(255, int(c * light)) for c in colour[:3]] + [255])
    command = [
        "ffmpeg", "-v", "error", "-y", "-f", "rawvideo", "-pix_fmt", "rgba", "-s", f"{size}x{size}", "-i", "pipe:0",
        "-vf", f"scale={PICTURE_PIXELS}:{PICTURE_PIXELS}:flags=area", "-frames:v", "1", str(path),
    ]
    subprocess.run(command, input=bytes(pixels), check=True)


def prepare(model: str):
    files = json.loads(fetch(f"https://api.polyhaven.com/files/{model}"))["gltf"]["1k"]["gltf"]
    gltf = json.loads(fetch(files["url"], files["md5"]))
    included = {name: fetch(f["url"], f["md5"]) for name, f in files["include"].items()}
    binary = included[gltf["buffers"][0]["uri"]]
    images = {i: included[image["uri"]] for i, image in enumerate(gltf.get("images", []))}

    tris = triangles(gltf, binary)
    low = [min(p[i] for t in tris for p in t[0]) for i in range(3)]
    high = [max(p[i] for t in tris for p in t[0]) for i in range(3)]
    draw_picture(tris, gltf, images, low, high, OUT / f"{model}.png")

    # Stand the model on its origin, whatever origin it was made with.
    scene = gltf["scenes"][gltf.get("scene", 0)]
    gltf["nodes"].append({
        "name": "OnFloor",
        "translation": [-(low[0] + high[0]) / 2, -low[1], -(low[2] + high[2]) / 2],
        "children": scene["nodes"],
    })
    scene["nodes"] = [len(gltf["nodes"]) - 1]
    glb = pack_glb(gltf, binary, images)
    (OUT / f"{model}.glb").write_bytes(glb)
    width, height, depth = (high[i] - low[i] for i in range(3))
    modes = sorted({m.get("alphaMode", "OPAQUE") for m in gltf["materials"]})
    print(f"{model}: {width:.3f} x {depth:.3f} x {height:.3f} m, {len(tris)} triangles, "
          f"{len(glb) / 1e6:.1f} MB, {','.join(modes)}, {gltf.get('extensionsUsed', [])}", flush=True)


if __name__ == "__main__":
    OUT.mkdir(parents=True, exist_ok=True)
    for name in sys.argv[1:] or MODELS:
        prepare(name)
