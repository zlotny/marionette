"""Exports the LiveKit WakeWord 2 encoder, without a wake phrase, as a streaming ONNX model with its embedding.

usage: wake_encoder_model.py <livekit-wakeword checkout> <encoders dir> wake_encoder.onnx   (needs torch, onnx)
The encoders dir is the unpacked encoders.tar.gz of the livekit/livekit-wakeword release v2.0.0.
"""
import os
import sys
import types

import onnx
from onnx import helper

checkout, encoders, target = sys.argv[1:4]
package = types.ModuleType("livekit")
package.__path__ = [f"{checkout}/client/python/src/livekit"]
sys.modules["livekit"] = package
os.environ["LIVEKIT_WAKEWORD_ENCODERS"] = encoders

from livekit.wakeword_train.encoders import load_pretrained  # noqa: E402
from livekit.wakeword_train.export import export_streaming  # noqa: E402

export_streaming(load_pretrained("standard").det.cpu().eval(), target)
model = onnx.load(target)
norm = next(n.output[0] for n in reversed(model.graph.node) if n.op_type == "LayerNormalization" and n.name.startswith("/norm"))
model.graph.node.append(helper.make_node("Identity", [norm], ["embedding"]))
model.graph.output.append(helper.make_empty_tensor_value_info("embedding"))
onnx.save(model, target)
