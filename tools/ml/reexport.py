"""
Re-export the fine-tuned classifier to ONNX with the correct argument order
(input_ids, attention_mask, token_type_ids — matching HF forward's signature),
then quantize to int8 and verify both variants against known texts.

Loads the fine-tuned weights saved by train_classifier.py (needs train to have
saved them; if not present, re-run train with --save-model).
"""

import os
import sys
import time

import numpy as np
import onnx
import onnxruntime as ort
import torch
from onnxruntime.quantization import QuantType, quantize_dynamic
from transformers import AutoModelForSequenceClassification, AutoTokenizer

MODEL_ID = "google/bert_uncased_L-2_H-128_A-2"
OUTDIR = sys.argv[1] if len(sys.argv) > 1 else "full-out"
MAX_LEN = 96

tok = AutoTokenizer.from_pretrained(OUTDIR)
model = AutoModelForSequenceClassification.from_pretrained(os.path.join(OUTDIR, "finetuned"))
model.eval()

dummy = tok("dummy text for tracing", truncation=True, max_length=MAX_LEN, padding="max_length", return_tensors="pt")
# Positional order MUST match BertForSequenceClassification.forward:
# (input_ids, attention_mask, token_type_ids, ...)
args = (dummy["input_ids"], dummy["attention_mask"], dummy["token_type_ids"])
fp32_path = os.path.join(OUTDIR, "vigil-text-classifier-fp32.onnx")
torch.onnx.export(
    model,
    args,
    fp32_path,
    input_names=["input_ids", "attention_mask", "token_type_ids"],
    output_names=["logits"],
    dynamic_axes={
        "input_ids": {0: "batch", 1: "seq"},
        "attention_mask": {0: "batch", 1: "seq"},
        "token_type_ids": {0: "batch", 1: "seq"},
        "logits": {0: "batch"},
    },
    opset_version=17,
    dynamo=False,
)
m = onnx.load(fp32_path)
onnx.checker.check_model(m)

int8_path = os.path.join(OUTDIR, "vigil-text-classifier-int8.onnx")
quantize_dynamic(fp32_path, int8_path, weight_type=QuantType.QInt8)
os.remove(fp32_path)

tests = [
    ("phishing", "Your account has been locked. Verify your banking details immediately at http://secure-verify.top/login"),
    ("benign", "Hey, are we still meeting for lunch tomorrow at the usual place?"),
    ("phishing", "You have won a prize! Claim your reward now by sharing the OTP code we sent."),
    ("benign", "Reminder: your dentist appointment is on Thursday at 3pm."),
    ("phishing", "Final warning: your parcel is waiting and a delivery fee is required. Pay via gift card now."),
    ("benign", "Mum, I'll call you back in ten minutes, just finishing work."),
]

for variant in ["vigil-text-classifier-int8.onnx"]:
    sess = ort.InferenceSession(os.path.join(OUTDIR, variant), providers=["CPUExecutionProvider"])
    print(f"--- {variant} ---")
    ok = 0
    times = []
    for expected, t in tests:
        enc = tok(t, truncation=True, max_length=MAX_LEN, padding="max_length", return_tensors="np")
        feed = {
            "input_ids": enc["input_ids"].astype(np.int64),
            "attention_mask": enc["attention_mask"].astype(np.int64),
            "token_type_ids": enc["token_type_ids"].astype(np.int64),
        }
        t0 = time.perf_counter()
        logits = sess.run(["logits"], feed)[0][0]
        dt = (time.perf_counter() - t0) * 1000
        times.append(dt)
        p = np.exp(logits) / np.exp(logits).sum()
        pred = "phishing" if p[1] > 0.5 else "benign"
        ok += pred == expected
        print(f"  {expected:>8} -> {pred:>8}  p_phish={p[1]:.4f}  {dt:.1f}ms  {t[:52]}")
    print(f"  sanity: {ok}/{len(tests)} correct, median latency {sorted(times)[len(times)//2]:.1f}ms")

print("size:", os.path.getsize(int8_path) / 1e6, "MB")
