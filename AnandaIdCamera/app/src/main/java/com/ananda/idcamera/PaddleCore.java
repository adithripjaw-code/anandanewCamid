package com.ananda.idcamera;

import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;

/** PaddleOCR PP-OCRv5 running on ONNX Runtime: text detection + English and Tamil recognisers. Pure Java (works on a PC too). */
final class PaddleCore {
    private static final class Rec { String name; OrtSession s; String input; List<String> dict; }

    private final OrtEnvironment env = OrtEnvironment.getEnvironment();
    private final OrtSession det;
    private final String detInput;
    private final List<Rec> recs = new ArrayList<>();
    int lastBoxes;

    PaddleCore(byte[] detModel) throws OrtException {
        det = env.createSession(detModel, options());
        detInput = det.getInputNames().iterator().next();
    }

    private static OrtSession.SessionOptions options() throws OrtException {
        OrtSession.SessionOptions o = new OrtSession.SessionOptions();
        o.setIntraOpNumThreads(Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors())));
        return o;
    }

    void addRecognizer(String name, byte[] model, List<String> dict) throws OrtException {
        Rec r = new Rec();
        r.name = name; r.s = env.createSession(model, options()); r.input = r.s.getInputNames().iterator().next(); r.dict = dict;
        recs.add(r);
    }

    /** @return text lines in reading order. */
    List<String> read(int[] argb, int w, int h) throws OrtException {
        int[] size = new int[2];
        float[] in = PaddlePost.detInput(argb, w, h, 960, size);
        float[] prob;
        try (OnnxTensor t = OnnxTensor.createTensor(env, FloatBuffer.wrap(in), new long[]{1, 3, size[1], size[0]});
             OrtSession.Result res = det.run(Collections.singletonMap(detInput, t))) {
            OnnxTensor o = (OnnxTensor) res.get(0);
            FloatBuffer fb = o.getFloatBuffer();
            prob = new float[fb.remaining()]; fb.get(prob);
        }
        int mw = size[0], mh = prob.length / Math.max(1, mw);
        List<PaddlePost.Box> boxes = PaddlePost.detBoxes(prob, mw, mh, w, h, 0.3f, 0.5f, 1.6f);
        lastBoxes = boxes.size();
        List<PaddlePost.Line> lines = new ArrayList<>();
        for (PaddlePost.Box b : boxes) {
            PaddlePost.Line best = null;
            for (Rec r : recs) {
                PaddlePost.Text tx = recognise(r, argb, w, h, b);
                if (best == null || tx.score > best.score + ("en".equals(best.model) ? 0.03f : 0f)) {
                    best = new PaddlePost.Line(); best.box = b; best.text = tx.text; best.score = tx.score; best.model = r.name;
                }
            }
            if (best != null && best.score >= 0.5f) lines.add(best);
        }
        return PaddlePost.toLines(lines);
    }

    private PaddlePost.Text recognise(Rec r, int[] argb, int w, int h, PaddlePost.Box b) throws OrtException {
        int[] W = new int[1];
        float[] in = PaddlePost.recInput(argb, w, h, b, W);
        try (OnnxTensor t = OnnxTensor.createTensor(env, FloatBuffer.wrap(in), new long[]{1, 3, 48, W[0]});
             OrtSession.Result res = r.s.run(Collections.singletonMap(r.input, t))) {
            OnnxTensor o = (OnnxTensor) res.get(0);
            long[] shape = o.getInfo().getShape();          // [1, T, C]
            FloatBuffer fb = o.getFloatBuffer();
            float[] out = new float[fb.remaining()]; fb.get(out);
            int C = (int) shape[shape.length - 1];
            int T = out.length / C;
            return PaddlePost.ctc(out, T, C, r.dict);
        }
    }
}
