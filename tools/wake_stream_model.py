"""Converts the openWakeWord embedding model to one that takes 8 new mel frames and cached convolution tails.

usage: wake_stream_model.py embedding_model.onnx embedding_stream.onnx   (needs onnx, onnxruntime, numpy)
"""
import sys

import numpy as np
import onnx
import onnxruntime as ort
from onnx import TensorProto, helper, numpy_helper

STRIDE, WINDOW, BINS = 8, 76, 32


def session(model):
    options = ort.SessionOptions()
    options.intra_op_num_threads = 1
    options.log_severity_level = 3
    return ort.InferenceSession(model if isinstance(model, str) else model.SerializeToString(), options)


def kernel(node):
    return next(list(a.ints) for a in node.attribute if a.name == "kernel_shape")


def time_convs(graph):
    return [n for n in graph.node if n.op_type == "Conv" and kernel(n)[0] == 3]


def convert(source, target):
    probe = onnx.load(source)
    inputs = [n.input[0] for n in time_convs(probe.graph)]
    probe.graph.output.extend(helper.make_empty_tensor_value_info(name) for name in inputs)
    shapes = [t.shape for t in session(probe).run(None, {"input_1": np.zeros((1, WINDOW, BINS, 1), np.float32)})[1:]]
    model = onnx.load(source)
    graph = model.graph
    nodes, states = [], []
    for node in graph.node:
        if node.op_type == "Reshape" and node.input[0] == "input_1":
            graph.initializer.append(numpy_helper.from_array(np.array([1, 1, STRIDE, BINS], np.int64), "stream_shape"))
            node.input[1] = "stream_shape"
        elif node.op_type == "Conv" and kernel(node)[0] == 3:
            name = f"c{len(states)}"
            states.append(name)
            nodes.append(helper.make_node("Concat", [name, node.input[0]], [f"{name}_cat"], axis=2))
            nodes.append(helper.make_node("Slice", [f"{name}_cat", "tail_start", "tail_end", "tail_axis"], [f"{name}_out"]))
            node.input[0] = f"{name}_cat"
        nodes.append(onnx.NodeProto.FromString(node.SerializeToString()))
    for name, value in (("tail_start", -2), ("tail_end", 2**31 - 1), ("tail_axis", 2)):
        graph.initializer.append(numpy_helper.from_array(np.array([value], np.int64), name))
    del graph.node[:]
    graph.node.extend(nodes)
    graph.input[0].type.CopyFrom(helper.make_tensor_type_proto(TensorProto.FLOAT, [1, STRIDE, BINS, 1]))
    for name, shape in zip(states, shapes):
        size = [1, shape[1], 2, shape[3]]
        graph.input.append(helper.make_tensor_value_info(name, TensorProto.FLOAT, size))
        graph.output.append(helper.make_tensor_value_info(f"{name}_out", TensorProto.FLOAT, size))
    del graph.value_info[:]
    onnx.save(model, target)


def check(source, target):
    full, stream = session(source), session(target)
    names = [o.name for o in stream.get_outputs()]
    mel = (np.random.default_rng(0).normal(size=(STRIDE * 60, BINS)) * 1.5 + 1).astype(np.float32)
    state = {i.name: np.zeros(i.shape, np.float32) for i in stream.get_inputs() if i.name != "input_1"}
    worst = 0.0
    for end in range(STRIDE, len(mel) + 1, STRIDE):
        out = dict(zip(names, stream.run(None, {"input_1": mel[None, end - STRIDE:end, :, None], **state})))
        state = {name: out[f"{name}_out"] for name in state}
        if end >= WINDOW:
            expected = full.run(None, {"input_1": mel[None, end - WINDOW:end, :, None]})[0]
            worst = max(worst, float(np.abs(expected.ravel() - out[names[0]].ravel()).max()))
    print(f"largest difference from the full model: {worst}")
    assert worst < 1e-3


if __name__ == "__main__":
    convert(*sys.argv[1:3])
    check(*sys.argv[1:3])
