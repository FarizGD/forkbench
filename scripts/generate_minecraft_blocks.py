#!/usr/bin/env python3
"""Build the Forkbench Minecraft block library from a Minecraft client jar.

Usage:
    python3 scripts/generate_minecraft_blocks.py <client.jar> [output_dir]

It reads blockstates, block models, block textures and the English language file
from the jar and writes:
    <output_dir>/blocks.json          block list with geometry, textures and names
    <output_dir>/blocks/<name>.png    all block textures used by the blocks

Default output_dir is assets/minecraft.
"""
import json
import os
import shutil
import sys
import zipfile

VERSION = "26.4.1"
VALID_FACES = ("north", "south", "east", "west", "up", "down")
TINT_TEXTURES = {
    "grass_block_top": "79c05a",
    "grass_block_side_overlay": "79c05a",
    "oak_leaves": "59ae30",
    "jungle_leaves": "30bb0b",
    "acacia_leaves": "8ab64d",
    "spruce_leaves": "619961",
    "birch_leaves": "80a755",
    "dark_oak_leaves": "4a8a24",
    "mangrove_leaves": "6ba32f",
    "cherry_leaves": "f3a8d1",
    "azalea_leaves": "6c9d3e",
    "flowering_azalea_leaves": "6c9d3e",
    "pale_oak_leaves": "878d83",
    "vine": "48b518",
    "lily_pad": "208030",
    "water_still": "3f76e4",
    "water_flow": "3f76e4",
    "water_overlay": "3f76e4",
    "redstone_wire": "ff0000",
    "sugar_cane": "82b54a",
}


def clean_tex(value):
    """Turn 'minecraft:block/stone' into 'stone'."""
    if not isinstance(value, str):
        return None
    value = value.strip()
    if value.startswith("#"):
        return value
    if value.startswith("minecraft:"):
        value = value[len("minecraft:"):]
    for prefix in ("block/", "blocks/"):
        if value.startswith(prefix):
            value = value[len(prefix):]
    return value


def read_json(zf, path):
    try:
        with zf.open(path) as f:
            return json.load(f)
    except Exception:
        return None


def resolve_model(zf, model_ref, cache):
    """Load a block model and merge its parent chain. Returns dict."""
    if not isinstance(model_ref, str):
        return {}
    ref = model_ref.strip()
    if ref.startswith("minecraft:"):
        ref = ref[len("minecraft:"):]
    if ref.startswith("block/"):
        ref = ref[len("block/"):]
    if ref in cache:
        return cache[ref]
    cache[ref] = {}
    raw = read_json(zf, "assets/minecraft/models/block/" + ref + ".json")
    if not isinstance(raw, dict):
        return {}
    merged = {}
    parent = raw.get("parent")
    if parent:
        merged = dict(resolve_model(zf, parent, cache))
        merged["textures"] = dict(merged.get("textures") or {})
    textures = dict(merged.get("textures") or {})
    textures.update(raw.get("textures") or {})
    merged["textures"] = textures
    if "elements" in raw:
        merged["elements"] = raw["elements"]
    cache[ref] = merged
    return merged


def default_variant(state):
    """Pick a representative model + rotation from a blockstate file."""
    if not isinstance(state, dict):
        return None
    variants = state.get("variants")
    if isinstance(variants, dict) and variants:
        # Prefer an empty key (default state), else the first key.
        key = "" if "" in variants else next(iter(variants))
        value = variants[key]
        if isinstance(value, list):
            value = value[0] if value else None
        if isinstance(value, dict):
            return value
    multipart = state.get("multipart")
    if isinstance(multipart, list) and multipart:
        part = multipart[0]
        apply = part.get("apply") if isinstance(part, dict) else None
        if isinstance(apply, list):
            apply = apply[0] if apply else None
        if isinstance(apply, dict):
            return apply
    return None


def build_block(zf, block_id, state, lang, model_cache, available_textures):
    variant = default_variant(state)
    if not variant or not variant.get("model"):
        return None
    model = resolve_model(zf, variant["model"], model_cache)
    raw_textures = model.get("textures") or {}
    elements = model.get("elements")
    if not isinstance(elements, list):
        elements = []

    def final_texture(ref):
        seen = set()
        while True:
            if isinstance(ref, dict):
                ref = ref.get("sprite")
            if isinstance(ref, str) and ref.startswith("#"):
                key = ref[1:]
                if key in seen:
                    return None
                seen.add(key)
                ref = raw_textures.get(key)
                continue
            break
        return clean_tex(ref)

    tex_names = []
    tex_index = {}
    out_elements = []
    for el in elements:
        if not isinstance(el, dict):
            continue
        frm = el.get("from")
        to = el.get("to")
        if not (isinstance(frm, list) and isinstance(to, list)):
            continue
        faces_in = el.get("faces") or {}
        # Skip overlay-only elements (grass side overlay would z-fight).
        resolved_faces = {}
        skip = True
        for face in VALID_FACES:
            fd = faces_in.get(face)
            if not isinstance(fd, dict):
                continue
            tex = final_texture(fd.get("texture"))
            if not tex or tex.endswith("_overlay"):
                continue
            if tex == "missingno" or tex not in available_textures:
                continue
            resolved_faces[face] = (tex, fd.get("uv"), fd.get("rotation", 0), fd.get("tintindex"))
            skip = False
        if skip or not resolved_faces:
            continue
        face_obj = {}
        for face, (tex, uv, rot, _tint) in resolved_faces.items():
            if tex not in tex_index:
                tex_index[tex] = len(tex_names)
                tex_names.append(tex)
            if not (isinstance(uv, list) and len(uv) == 4):
                uv = [0, 0, 16, 16]
            entry = [tex_index[tex]] + [round(float(v), 3) for v in uv]
            if rot:
                entry.append(int(rot))
            face_obj[face] = entry
        item = {"f": [round(float(v), 3) for v in frm], "t": [round(float(v), 3) for v in to], "faces": face_obj}
        rotation = el.get("rotation")
        if isinstance(rotation, dict) and rotation.get("angle"):
            axis = rotation.get("axis", "y")
            origin = rotation.get("origin", [8, 8, 8])
            item["r"] = [axis, round(float(rotation["angle"]), 3), [round(float(v), 3) for v in origin]]
        out_elements.append(item)
    if not out_elements:
        # Models without geometry (liquids, shulker boxes, ...): build a cube.
        fallback = None
        if block_id == "water":
            fallback = "water_still"
        elif block_id == "lava":
            fallback = "lava_still"
        elif block_id.endswith("shulker_box"):
            for cand in (block_id, "shulker_box"):
                if cand in available_textures:
                    fallback = cand
                    break
        if not fallback:
            return None
        if fallback not in tex_index:
            tex_index[fallback] = len(tex_names)
            tex_names.append(fallback)
        fi = tex_index[fallback]
        out_elements = [{"f": [0, 0, 0], "t": [16, 16, 16], "faces": {
            face: [fi, 0, 0, 16, 16] for face in VALID_FACES
        }}]

    entry = {
        "id": block_id,
        "name": lang.get("block.minecraft." + block_id, block_id.replace("_", " ").title()),
        "textures": tex_names,
        "elements": out_elements,
    }
    tint = {}
    for i, tex in enumerate(tex_names):
        if tex in TINT_TEXTURES:
            tint[str(i)] = TINT_TEXTURES[tex]
    if tint:
        entry["tint"] = tint
    if variant.get("y"):
        entry["ry"] = int(variant["y"])
    if variant.get("x"):
        entry["rx"] = int(variant["x"])
    return entry


def main():
    if len(sys.argv) < 2:
        print(__doc__)
        sys.exit(1)
    jar_path = sys.argv[1]
    root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
    out_dir = sys.argv[2] if len(sys.argv) > 2 else os.path.join(root, "assets/minecraft")
    tex_dir = os.path.join(out_dir, "blocks")
    os.makedirs(tex_dir, exist_ok=True)

    zf = zipfile.ZipFile(jar_path)
    names = zf.namelist()
    lang_raw = read_json(zf, "assets/minecraft/lang/en_us.json") or {}
    lang = lang_raw if isinstance(lang_raw, dict) else {}

    available_textures = set()
    for n in names:
        if n.startswith("assets/minecraft/textures/block/") and n.endswith(".png"):
            available_textures.add(os.path.basename(n)[:-4])

    model_cache = {}
    blocks = []
    used_textures = set()
    for name in sorted(names):
        if not (name.startswith("assets/minecraft/blockstates/") and name.endswith(".json")):
            continue
        block_id = os.path.basename(name)[:-5]
        state = read_json(zf, name)
        entry = build_block(zf, block_id, state, lang, model_cache, available_textures)
        if entry:
            blocks.append(entry)
            used_textures.update(entry["textures"])

    # Copy block textures. Fallback to old "blocks" folder names if needed.
    available = {}
    for name in names:
        if name.startswith("assets/minecraft/textures/block/") and name.endswith(".png"):
            available[os.path.basename(name)[:-4]] = name
    missing = []
    for tex in sorted(used_textures):
        src = available.get(tex)
        if not src:
            missing.append(tex)
            continue
        with zf.open(src) as fin, open(os.path.join(tex_dir, tex + ".png"), "wb") as fout:
            shutil.copyfileobj(fin, fout)

    # Remove stale textures from older runs.
    keep = {t + ".png" for t in used_textures}
    for fn in os.listdir(tex_dir):
        if fn.endswith(".png") and fn not in keep:
            os.remove(os.path.join(tex_dir, fn))

    out = {"version": VERSION, "blocks": blocks}
    with open(os.path.join(out_dir, "blocks.json"), "w", encoding="utf-8") as f:
        json.dump(out, f, separators=(",", ":"), ensure_ascii=False)
    size = os.path.getsize(os.path.join(out_dir, "blocks.json"))
    print("version", VERSION)
    print("blocks", len(blocks))
    print("textures", len(keep), "missing", len(missing))
    if missing:
        print("missing texture names:", ", ".join(missing[:30]))
    print("blocks.json bytes", size)


if __name__ == "__main__":
    main()
