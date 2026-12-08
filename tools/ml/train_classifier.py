"""
Vigil OS on-device text classifier — training + export pipeline.

Trains a tiny MobileBERT-family encoder (google-bert/bert_uncased_L-2_H-128_A-2,
Apache-2.0) on the ealvaradob/phishing-dataset "texts" subset (Apache-2.0,
20,137 texts: 12,465 benign / 7,672 phishing) for binary message-risk
classification, evaluates it honestly, and exports a dynamically-quantized
ONNX model for on-device inference via ONNX Runtime.

Outputs (written to --outdir):
  vigil-text-classifier-int8.onnx   quantized model for the Android app
  tokenizer-vocab.txt               WordPiece vocab (copied from checkpoint)
  training-report.json              honest metrics + full provenance card
"""

import argparse
import json
import os
import shutil
import time

import numpy as np
import torch
from sklearn.metrics import accuracy_score, classification_report, precision_recall_fscore_support, roc_auc_score
from sklearn.model_selection import train_test_split
from torch.utils.data import DataLoader, Dataset
from transformers import AutoModelForSequenceClassification, AutoTokenizer

MODEL_ID = "google/bert_uncased_L-2_H-128_A-2"  # MobileBERT-family tiny BERT, Apache-2.0
MAX_LEN = 96
SEED = 42


class TextDataset(Dataset):
    def __init__(self, texts, labels, tokenizer):
        self.enc = tokenizer(
            texts, truncation=True, max_length=MAX_LEN, padding="max_length", return_tensors="pt"
        )
        self.labels = torch.tensor(labels, dtype=torch.long)

    def __len__(self):
        return len(self.labels)

    def __getitem__(self, i):
        item = {k: v[i] for k, v in self.enc.items()}
        item["labels"] = self.labels[i]
        return item


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--data", required=True, help="path to texts.json")
    ap.add_argument("--outdir", required=True)
    ap.add_argument("--epochs", type=int, default=3)
    ap.add_argument("--batch-size", type=int, default=64)
    ap.add_argument("--lr", type=float, default=5e-4)
    args = ap.parse_args()
    os.makedirs(args.outdir, exist_ok=True)

    torch.manual_seed(SEED)
    np.random.seed(SEED)

    print("Loading dataset...")
    data = json.load(open(args.data, encoding="utf-8"))
    texts, labels = [], []
    for d in data:
        t = d.get("text", "").strip()
        if t:
            texts.append(t)
            labels.append(int(d["label"]))  # 0 benign, 1 phishing
    print(f"Loaded {len(texts)} texts ({sum(labels)} phishing / {len(labels)-sum(labels)} benign)")

    idx = list(range(len(texts)))
    train_idx, temp_idx = train_test_split(
        idx, test_size=0.30, random_state=SEED, stratify=labels
    )
    val_idx, test_idx = train_test_split(
        temp_idx, test_size=0.50, random_state=SEED, stratify=[labels[i] for i in temp_idx]
    )
    sel = lambda ids: ([texts[i] for i in ids], [labels[i] for i in ids])
    train_texts, train_labels = sel(train_idx)
    val_texts, val_labels = sel(val_idx)
    test_texts, test_labels = sel(test_idx)
    print(f"train={len(train_idx)} val={len(val_idx)} test={len(test_idx)}")

    tok = AutoTokenizer.from_pretrained(MODEL_ID)
    model = AutoModelForSequenceClassification.from_pretrained(MODEL_ID, num_labels=2)

    train_loader = DataLoader(TextDataset(train_texts, train_labels, tok), batch_size=args.batch_size, shuffle=True)
    val_loader = DataLoader(TextDataset(val_texts, val_labels, tok), batch_size=128)

    device = torch.device("cpu")
    model.to(device)
    optim = torch.optim.AdamW(model.parameters(), lr=args.lr, weight_decay=0.01)
    total = max(1, len(train_loader) * args.epochs)
    sched = torch.optim.lr_scheduler.OneCycleLR(optim, max_lr=args.lr, total_steps=total)

    def evaluate(loader):
        model.eval()
        probs, golds = [], []
        with torch.no_grad():
            for batch in loader:
                batch = {k: v.to(device) for k, v in batch.items()}
                out = model(**batch)
                probs.extend(torch.softmax(out.logits, dim=-1)[:, 1].tolist())
                golds.extend(batch["labels"].tolist())
        preds = [int(p >= 0.5) for p in probs]
        return golds, probs, preds

    print("Training...")
    for epoch in range(args.epochs):
        model.train()
        running = 0.0
        t0 = time.time()
        for step, batch in enumerate(train_loader):
            batch = {k: v.to(device) for k, v in batch.items()}
            out = model(**batch)
            loss = out.loss
            optim.zero_grad()
            loss.backward()
            torch.nn.utils.clip_grad_norm_(model.parameters(), 1.0)
            optim.step()
            sched.step()
            running += loss.item()
            if step % 100 == 0:
                print(f"  epoch {epoch+1} step {step}/{len(train_loader)} loss={loss.item():.4f}")
        golds, probs, preds = evaluate(val_loader)
        acc = accuracy_score(golds, preds)
        p, r, f1, _ = precision_recall_fscore_support(golds, preds, average="binary", zero_division=0)
        print(f"epoch {epoch+1}: mean_loss={running/len(train_loader):.4f} val_acc={acc:.4f} val_p={p:.4f} val_r={r:.4f} val_f1={f1:.4f} ({time.time()-t0:.0f}s)")

    print("Final test evaluation...")
    test_ds = TextDataset(test_texts, test_labels, tok)
    test_loader = DataLoader(test_ds, batch_size=128)
    golds, probs, preds = evaluate(test_loader)
    acc = accuracy_score(golds, preds)
    p, r, f1, _ = precision_recall_fscore_support(golds, preds, average="binary", zero_division=0)
    auc = roc_auc_score(golds, probs)
    report = classification_report(golds, preds, target_names=["benign", "phishing"], zero_division=0)
    print(report)
    print(f"TEST: acc={acc:.4f} precision={p:.4f} recall={r:.4f} f1={f1:.4f} auc={auc:.4f}")

    # ---- Export: float32 ONNX, then dynamic int8 quantization ----
    print("Exporting ONNX...")
    model.eval()
    dummy = {k: v[:1].to(device) for k, v in test_ds.enc.items()}
    onnx_path = os.path.join(args.outdir, "vigil-text-classifier-fp32.onnx")
    torch.onnx.export(
        model,
        (dummy["input_ids"], dummy["token_type_ids"], dummy["attention_mask"]),
        onnx_path,
        input_names=["input_ids", "token_type_ids", "attention_mask"],
        output_names=["logits"],
        dynamic_axes={
            "input_ids": {0: "batch", 1: "seq"},
            "token_type_ids": {0: "batch", 1: "seq"},
            "attention_mask": {0: "batch", 1: "seq"},
            "logits": {0: "batch"},
        },
        opset_version=17,
        dynamo=False,
    )

    import onnx
    from onnxruntime.quantization import quantize_dynamic, QuantType

    m = onnx.load(onnx_path)
    onnx.checker.check_model(m)
    q_path = os.path.join(args.outdir, "vigil-text-classifier-int8.onnx")
    quantize_dynamic(onnx_path, q_path, weight_type=QuantType.QInt8)

    fp32_mb = os.path.getsize(onnx_path) / 1e6
    int8_mb = os.path.getsize(q_path) / 1e6
    print(f"fp32: {fp32_mb:.1f} MB  int8: {int8_mb:.1f} MB")
    os.remove(onnx_path)

    tok.save_pretrained(args.outdir)  # writes vocab.txt (+ tokenizer files)
    model.save_pretrained(os.path.join(args.outdir, "finetuned"))  # weights for ONNX re-export

    card = {
        "model_architecture": "google/bert_uncased_L-2_H-128_A-2 (MobileBERT-family tiny encoder)",
        "model_license": "Apache-2.0",
        "model_source": "https://huggingface.co/google/bert_uncased_L-2_H-128_A-2",
        "fine_tuning_dataset": "ealvaradob/phishing-dataset, texts.json subset",
        "dataset_license": "Apache-2.0",
        "dataset_source": "https://huggingface.co/datasets/ealvaradob/phishing-dataset",
        "labels": {0: "benign", 1: "phishing"},
        "max_sequence_length": MAX_LEN,
        "epochs": args.epochs,
        "learning_rate": args.lr,
        "batch_size": args.batch_size,
        "quantization": "dynamic int8 (weights QInt8, activations float)",
        "model_size_fp32_mb": round(fp32_mb, 1),
        "model_size_int8_mb": round(int8_mb, 1),
        "test_accuracy": round(acc, 4),
        "test_precision": round(p, 4),
        "test_recall": round(r, 4),
        "test_f1": round(f1, 4),
        "test_auc": round(auc, 4),
        "seed": SEED,
    }
    with open(os.path.join(args.outdir, "training-report.json"), "w") as f:
        json.dump(card, f, indent=2)
    print("Wrote training-report.json")
    print("DONE")


if __name__ == "__main__":
    main()
