"""Makes app/src/main/assets/pronounce: the small model that hears single sounds of English, for checking how a word is said.
Usage: build-pronounce.py MODEL_FOLDER CMUDICT (needs onnx and numpy)

MODEL_FOLDER is the unpacked sherpa-onnx-kws-zipformer-zh-en-3M-2025-12-20 (Apache 2.0) from
https://github.com/k2-fsa/sherpa-onnx/releases/tag/kws-models. CMUDICT is cmudict.dict from https://github.com/cmusphinx/cmudict (BSD).
The model hears Chinese too, and takes a badly said English word for it. Its last step gets a mask that leaves only the English sounds.
"""
import os, re, shutil, sys
import numpy as np, onnx
from onnx import helper, numpy_helper

model, words = sys.argv[1:3]
out = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "app", "src", "main", "assets", "pronounce")
os.makedirs(out, exist_ok=True)
name = "-epoch-13-avg-2-chunk-16-left-64"
shutil.copy(f"{model}/encoder{name}.int8.onnx", f"{out}/encoder.onnx")
shutil.copy(f"{model}/decoder{name}.onnx", f"{out}/decoder.onnx")
shutil.copy(f"{model}/tokens.txt", out)

tokens = [line.rsplit(" ", 1) for line in open(f"{model}/tokens.txt", encoding="utf-8")]
mask = np.zeros(len(tokens), "float32")
for token, number in tokens:
    if not re.fullmatch(r"[A-Z]+[0-2]?|<blk>", token):
        mask[int(number)] = -1000
joiner = onnx.load(f"{model}/joiner{name}.int8.onnx")
for node in joiner.graph.node:
    for i, output in enumerate(node.output):
        if output == "logit":
            node.output[i] = "all_sounds"
joiner.graph.initializer.append(numpy_helper.from_array(mask, "not_english"))
joiner.graph.node.append(helper.make_node("Add", ["all_sounds", "not_english"], ["logit"]))
onnx.checker.check_model(joiner)
onnx.save(joiner, f"{out}/joiner.onnx")

with open(f"{out}/words.txt", "w", encoding="utf-8", newline="\n") as file:
    for line in open(words, encoding="utf-8"):
        word, sounds = line.split("#")[0].strip().split(" ", 1)
        # "read(2)" is another way to say "read".
        word = re.sub(r"\(\d+\)$", "", word).upper()
        if re.fullmatch(r"[A-Z']+", word):
            file.write(f"{word} {sounds.strip()}\n")
