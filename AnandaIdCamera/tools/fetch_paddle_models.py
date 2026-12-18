"""Downloads PaddleOCR PP-OCRv5 ONNX models (text detection + English + Tamil recognition)
into app/src/main/assets/paddle. Run by the GitHub build; falls back to a community mirror."""
import glob, os, shutil, sys
import yaml
from huggingface_hub import snapshot_download, hf_hub_download

OUT = 'app/src/main/assets/paddle'
os.makedirs(OUT, exist_ok=True)


def official(repo, onnx_dest, dict_dest=None):
    try:
        d = snapshot_download(repo_id=repo)
    except Exception as e:
        print('  could not download', repo, '-', e)
        return False
    onnx = sorted(glob.glob(d + '/**/*.onnx', recursive=True))
    print('  files in', repo, ':', [os.path.relpath(p, d) for p in glob.glob(d + '/**/*', recursive=True)])
    if not onnx:
        return False
    shutil.copy(onnx[0], os.path.join(OUT, onnx_dest))
    if dict_dest:
        chars = None
        for y in glob.glob(d + '/**/*.yml', recursive=True) + glob.glob(d + '/**/*.yaml', recursive=True):
            try:
                cfg = yaml.safe_load(open(y, encoding='utf-8')) or {}
            except Exception:
                continue
            pp = cfg.get('PostProcess') or {}
            if pp.get('character_dict'):
                chars = pp['character_dict']
                break
        if chars is None:
            txt = glob.glob(d + '/**/*dict*.txt', recursive=True)
            if txt:
                chars = [l.rstrip('\r\n') for l in open(txt[0], encoding='utf-8')]
        if not chars:
            print('  no character dictionary in', repo)
            return False
        with open(os.path.join(OUT, dict_dest), 'w', encoding='utf-8') as f:
            f.write('\n'.join(str(c) for c in chars))
        print('  dictionary:', len(chars), 'characters')
    print('OK', repo)
    return True


def mirror(path, dest):
    p = hf_hub_download('monkt/paddleocr-onnx', path)
    shutil.copy(p, os.path.join(OUT, dest))
    print('OK mirror', path)


if not official('PaddlePaddle/PP-OCRv5_mobile_det_onnx', 'det.onnx'):
    mirror('detection/v5/det.onnx', 'det.onnx')
if not official('PaddlePaddle/en_PP-OCRv5_mobile_rec_onnx', 'en_rec.onnx', 'en_dict.txt'):
    mirror('languages/english/rec.onnx', 'en_rec.onnx'); mirror('languages/english/dict.txt', 'en_dict.txt')
if not official('PaddlePaddle/ta_PP-OCRv5_mobile_rec_onnx', 'ta_rec.onnx', 'ta_dict.txt'):
    print('Tamil PP-OCRv5 not found - using the older PP-OCRv3 Tamil model')
    mirror('languages/tamil/rec.onnx', 'ta_rec.onnx'); mirror('languages/tamil/dict.txt', 'ta_dict.txt')

for f in sorted(os.listdir(OUT)):
    print(f, os.path.getsize(os.path.join(OUT, f)), 'bytes')
need = ['det.onnx', 'en_rec.onnx', 'en_dict.txt', 'ta_rec.onnx', 'ta_dict.txt']
missing = [n for n in need if not os.path.exists(os.path.join(OUT, n))]
if missing:
    sys.exit('Missing model files: %s' % missing)
