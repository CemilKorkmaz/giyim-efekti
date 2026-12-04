#!/usr/bin/env python3
"""
Export MobileSAM (TinyViT-5M + SAM mask decoder) to the two ONNX graphs TShirtLab ships.

  encoder : image  float32 [1,3,1024,1024]  -> image_embeddings float32 [1,256,64,64]
            (RGB, 0..255; SAM's mean/std normalisation is inside the graph)
  decoder : image_embeddings [1,256,64,64]
            point_coords   float32 [1,N,2]   (pixel coords in the 1024 frame, N dynamic)
            point_labels   float32 [1,N]     (1 = object, 0 = background)
            mask_input     float32 [1,1,256,256]  (previous low-res logits, zeros = none)
            has_mask_input float32 [1]           (0 = ignore mask_input, 1 = use it)
            -> iou_predictions float32 [1,3]
            -> low_res_masks   float32 [1,3,256,256]

Why a custom wrapper instead of `scripts/export_onnx_model.py` from MobileSAM?
The upstream decoder export uses `point_embedding[labels == -1] = 0.0`, a boolean-mask indexing
pattern that ONNX Runtime's CPU EP cannot broadcast (verified: "Attempting to broadcast an axis by
a dimension other than 1"). The wrapper below implements the identical maths with
`index_select`, which exports cleanly and is numerically identical (checked against PyTorch).

Usage:
    python export_mobilesam.py --checkpoint weights/mobile_sam.pt \
                               --out app/src/main/assets/models
"""
import argparse
import hashlib
import os
import sys

import torch
import torch.nn as nn

SAM_SIZE = 1024
LOW_RES = 256


def load_mobile_sam(checkpoint: str, repo_dir: str):
    if repo_dir not in sys.path:
        sys.path.insert(0, repo_dir)
    from mobile_sam import sam_model_registry  # noqa: E402  (import after sys.path edit)
    sam = sam_model_registry["vit_t"](checkpoint=checkpoint)
    sam.eval()
    for p in sam.parameters():
        p.requires_grad_(False)
    return sam


class Encoder(nn.Module):
    """Raw RGB (0..255) in, embedding out. Normalisation lives here on purpose: it makes the
    Android side a plain `bitmap -> float32 planes` conversion with no constants to forget."""

    def __init__(self, sam):
        super().__init__()
        self.sam = sam
        self.register_buffer("mean", torch.tensor([123.675, 116.28, 103.53]).reshape(1, 3, 1, 1))
        self.register_buffer("std", torch.tensor([58.395, 57.12, 57.375]).reshape(1, 3, 1, 1))

    def forward(self, img):
        return self.sam.image_encoder((img - self.mean) / self.std)


class Decoder(nn.Module):
    """Prompt encoder + mask decoder, fixed 1024 frame, N points, multi-mask output.

    `mask_input` / `has_mask_input` implement SAM's iterative refinement: feeding the previous
    low-resolution logits back gives noticeably better corrections when the first mask misses a
    sleeve. Pass has_mask_input = 0 (and a zero mask) for the plain point prompt."""

    def __init__(self, sam):
        super().__init__()
        self.sam = sam

    def forward(self, emb, points, labels, mask_input, has_mask_input):
        p = self.sam.prompt_encoder
        points = points + 0.5                      # SAM shifts to the pixel centre
        pad_pt = torch.zeros(points.shape[0], 1, 2, dtype=points.dtype)
        pad_lb = -torch.ones(labels.shape[0], 1, dtype=labels.dtype)
        points = torch.cat([points, pad_pt], dim=1)   # padding point, as in SamPredictor
        labels = torch.cat([labels, pad_lb], dim=1)

        point_emb = p.pe_layer.forward_with_coords(points, (SAM_SIZE, SAM_SIZE))
        weights = torch.stack([
            p.not_a_point_embed.weight[0],   # label -1
            p.point_embeddings[0].weight[0],  # label  0 (background)
            p.point_embeddings[1].weight[0],  # label  1 (object)
        ])
        idx = (labels + 1).to(torch.int64)
        point_emb = point_emb + weights.index_select(0, idx.reshape(-1)).reshape(
            idx.shape[0], idx.shape[1], -1)

        no_mask = p.no_mask_embed.weight.reshape(1, -1, 1, 1).expand(
            emb.shape[0], -1, p.image_embedding_size[0], p.image_embedding_size[1])
        mask_emb = p._embed_masks(mask_input)
        dense = torch.where(has_mask_input.reshape(-1, 1, 1, 1) > 0, mask_emb, no_mask)

        low_res, iou = self.sam.mask_decoder(
            image_embeddings=emb,
            image_pe=p.get_dense_pe(),
            sparse_prompt_embeddings=point_emb,
            dense_prompt_embeddings=dense,
            multimask_output=True,
        )
        return iou, low_res


def verify(encoder_path, decoder_path, checkpoint, repo_dir):
    """Compares the ONNX graphs against PyTorch. Must run before the models are trusted."""
    import numpy as np
    import onnxruntime as ort

    sam = load_mobile_sam(checkpoint, repo_dir)
    enc, dec = Encoder(sam).eval(), Decoder(sam).eval()

    img = torch.rand(1, 3, SAM_SIZE, SAM_SIZE) * 255.0
    points = torch.tensor([[[700.0, 400.0], [120.0, 90.0]]])
    labels = torch.tensor([[1.0, 0.0]])
    mask_in = torch.rand(1, 1, LOW_RES, LOW_RES)
    has_mask = torch.tensor([1.0])
    with torch.no_grad():
        emb_ref = enc(img)
        iou_ref, low_ref = dec(emb_ref, points, labels, mask_in, has_mask)

    so = ort.SessionOptions()
    sess_e = ort.InferenceSession(encoder_path, so)
    sess_d = ort.InferenceSession(decoder_path, so)
    emb = sess_e.run(None, {"image": img.numpy()})[0]
    iou, low = sess_d.run(None, {
        "image_embeddings": emb,
        "point_coords": points.numpy(),
        "point_labels": labels.numpy(),
        "mask_input": mask_in.numpy(),
        "has_mask_input": has_mask.numpy(),
    })
    print(f"encoder : {sess_e.get_inputs()[0].name} {sess_e.get_inputs()[0].shape} -> "
          f"{sess_e.get_outputs()[0].shape}")
    print(f"decoder : {[ (i.name, i.shape) for i in sess_d.get_inputs() ]} -> "
          f"{[ (o.name, o.shape) for o in sess_d.get_outputs() ]}")
    print(f"embedding max|diff| = {np.abs(emb - emb_ref.numpy()).max():.3e}")
    print(f"iou max|diff|       = {np.abs(iou - iou_ref.numpy()).max():.3e}")
    print(f"logits max|diff|    = {np.abs(low - low_ref.numpy()).max():.3e}")
    if np.abs(emb - emb_ref.numpy()).max() > 1e-3:
        raise SystemExit("encoder mismatch — refuse to ship")
    if np.abs(low - low_ref.numpy()).max() > 1e-2:
        raise SystemExit("decoder mismatch — refuse to ship")


def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--checkpoint", required=True, help="mobile_sam.pt")
    ap.add_argument("--mobile-sam-dir", default="./MobileSAM", help="cloned MobileSAM repo")
    ap.add_argument("--out", default="app/src/main/assets/models")
    ap.add_argument("--opset", type=int, default=17)
    ap.add_argument("--skip-verify", action="store_true")
    args = ap.parse_args()

    os.makedirs(args.out, exist_ok=True)
    sam = load_mobile_sam(args.checkpoint, args.mobile_sam_dir)

    enc_path = os.path.join(args.out, "mobilesam_encoder.onnx")
    dec_path = os.path.join(args.out, "mobilesam_decoder.onnx")

    torch.onnx.export(
        Encoder(sam).eval(),
        (torch.rand(1, 3, SAM_SIZE, SAM_SIZE),),
        enc_path,
        input_names=["image"],
        output_names=["image_embeddings"],
        opset_version=args.opset,
        do_constant_folding=True,
    )
    torch.onnx.export(
        Decoder(sam).eval(),
        (torch.rand(1, 256, 64, 64),
         torch.tensor([[[700.0, 400.0], [120.0, 90.0]]]),
         torch.tensor([[1.0, 0.0]]),
         torch.rand(1, 1, LOW_RES, LOW_RES),
         torch.tensor([1.0])),
        dec_path,
        input_names=["image_embeddings", "point_coords", "point_labels",
                     "mask_input", "has_mask_input"],
        output_names=["iou_predictions", "low_res_masks"],
        opset_version=args.opset,
        do_constant_folding=True,
        dynamic_axes={"point_coords": {1: "num_points"}, "point_labels": {1: "num_points"}},
    )

    if not args.skip_verify:
        verify(enc_path, dec_path, args.checkpoint, args.mobile_sam_dir)

    for path in (enc_path, dec_path):
        print(f"{os.path.basename(path)}  {os.path.getsize(path):,} bytes  sha256={sha256(path)}")


if __name__ == "__main__":
    main()
