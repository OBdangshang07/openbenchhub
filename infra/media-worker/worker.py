"""Trusted, resource-limited image decoder. No user code, shell or remote fetching."""
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import threading
import multiprocessing
import unicodedata
import warnings
import zipfile
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from PIL import Image, ImageOps

ROOT = Path(os.environ.get('MEDIA_ROOT', '/data')).resolve()
MAX_SET = int(os.environ.get('IMAGE_SET_MAX_BYTES', 512 * 1024 * 1024))
MAX_IMAGE = int(os.environ.get('IMAGE_MAX_BYTES', 25 * 1024 * 1024))
MAX_COUNT = int(os.environ.get('IMAGE_MAX_COUNT', 500))
CHUNK = 8 * 1024 * 1024
Image.MAX_IMAGE_PIXELS = 40_000_000
warnings.simplefilter('error', Image.DecompressionBombWarning)
LOCK = threading.Lock()

def child_process(upload_id):
    result_path = ROOT / 'image-uploads' / upload_id / 'processor-result.json'
    try:
        process(upload_id)
        result = {'ok': True}
    except Exception as ex:
        result = {'ok': False, 'message': str(ex)[:1800]}
    result_path.write_text(json.dumps(result, ensure_ascii=False), 'utf-8')

def sha(path):
    digest = hashlib.sha256()
    with path.open('rb') as src:
        for block in iter(lambda: src.read(65536), b''):
            digest.update(block)
    return digest.hexdigest()

def safe_path(name):
    name = unicodedata.normalize('NFC', name)
    if (not name or len(name) > 180 or any(c in '\\:<>"|?*%' or unicodedata.category(c) in ('Cc','Cf') for c in name)
            or any(p in ('', '.', '..') or p.endswith(('.', ' ')) or re.fullmatch(r'CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9]',p.split('.')[0].upper()) for p in name.split('/'))):
        raise ValueError('文件路径不安全：' + name[:100])
    return name

def copy_limited(src, target, limit):
    total = 0
    with target.open('xb') as out:
        for block in iter(lambda: src.read(65536), b''):
            total += len(block)
            if total > limit:
                raise ValueError('文件或解压内容超过容量限制')
            out.write(block)
    return total

def process(upload_id):
    if not re.fullmatch(r'[0-9a-f-]{36}', upload_id):
        raise ValueError('无效上传编号')
    incoming = ROOT / 'image-uploads' / upload_id
    request = json.loads((incoming / 'request.json').read_text('utf-8'))
    output = ROOT / upload_id
    # Reprocessing after a worker crash is deterministic. API publishes only after success.
    if output.exists():
        shutil.rmtree(output)
    output.mkdir()
    original = output / 'expanded'
    original.mkdir()
    assembled = incoming / 'assembled'
    if assembled.exists():
        shutil.rmtree(assembled)
    assembled.mkdir()
    files = request['files']
    for index, item in enumerate(files):
        with (assembled / str(index)).open('wb') as dest:
            remaining = item['sizeBytes']
            for part in range((remaining + CHUNK - 1) // CHUNK):
                source = incoming / f'{index}-{part}.part'
                expected = min(CHUNK, remaining)
                if source.stat().st_size != expected:
                    raise ValueError('分片不完整，请重新上传')
                with source.open('rb') as src:
                    shutil.copyfileobj(src, dest, 65536)
                remaining -= expected
        if item.get('sha256') and sha(assembled / str(index)) != item['sha256']:
            raise ValueError('文件摘要不一致，请重新选择原文件')
    skipped, seen, image_names, total = [], set(), [], 0
    archive = len(files) == 1 and files[0]['filename'].lower().endswith('.zip')
    def add(name, src, declared):
        nonlocal total
        name = safe_path(name)
        key = name.casefold()
        if key in seen:
            raise ValueError('存在重复或仅大小写不同的文件：' + name)
        seen.add(key)
        if name.startswith('__MACOSX/') or Path(name).name.startswith('.'):
            skipped.append(name)
            return
        if Path(name).suffix.lower() not in ('.jpg', '.jpeg', '.png', '.webp'):
            skipped.append(name)
            return
        if declared > MAX_IMAGE or declared <= 0:
            raise ValueError('图片超过单张限制或为空：' + name)
        target = original / name
        target.parent.mkdir(parents=True, exist_ok=True)
        total += copy_limited(src, target, min(MAX_IMAGE, MAX_SET-total))
        image_names.append(name)
        if len(image_names) > MAX_COUNT:
            raise ValueError('图片数量超过限制')
    if archive:
        shutil.copyfile(assembled / '0', output / 'blob')
        with zipfile.ZipFile(output / 'blob') as z:
            if len(z.infolist()) > 2000:
                raise ValueError('压缩包条目过多')
            # Check all entry paths and declared expansion, including ignored non-image files.
            if sum(e.file_size for e in z.infolist()) > MAX_SET:
                raise ValueError('ZIP 实际解压容量超过限制')
            for entry in z.infolist():
                safe_path(entry.filename.rstrip('/') if entry.is_dir() else entry.filename)
                if (entry.external_attr >> 16) & 0o170000 == 0o120000:
                    raise ValueError('图片集不接受符号链接')
                if entry.flag_bits & 1:
                    raise ValueError('图片集不接受加密 ZIP')
                if not entry.is_dir():
                    with z.open(entry) as src:
                        add(entry.filename, src, entry.file_size)
    else:
        for index, item in enumerate(files):
            with (assembled / str(index)).open('rb') as src:
                add(item['filename'], src, item['sizeBytes'])
        with zipfile.ZipFile(output / 'blob', 'w', compression=zipfile.ZIP_STORED) as z:
            for name in image_names:
                info = zipfile.ZipInfo(name, (1980, 1, 1, 0, 0, 0))
                with z.open(info, 'w', force_zip64=True) as dst, (original / name).open('rb') as src:
                    shutil.copyfileobj(src, dst, 65536)
    if not image_names:
        raise ValueError('未找到可用图片；支持 JPG、PNG、WebP')
    displays = output / 'images'
    displays.mkdir()
    items = []
    for index, name in enumerate(sorted(image_names)):
        path = original / name
        with Image.open(path) as image:
            if image.format not in ('JPEG', 'PNG', 'WEBP') or getattr(image, 'is_animated', False):
                raise ValueError('不支持的图片内容或动画：' + name)
            width, height = image.size
            if width * height > Image.MAX_IMAGE_PIXELS or width <= 0 or height <= 0:
                raise ValueError('图片像素数超过限制：' + name)
            image.load()
            shown = ImageOps.exif_transpose(image).convert('RGBA' if image.mode in ('RGBA', 'LA', 'P') else 'RGB')
            shown.thumbnail((4096, 4096), Image.Resampling.LANCZOS)
            ident = f'image-{index+1:04d}'
            # Derived previews use one fixed policy. Originals are never modified.
            shown.save(displays / f'{ident}.webp', 'WEBP', quality=95, method=3)
            shown.thumbnail((480, 480), Image.Resampling.LANCZOS)
            shown.save(displays / f'{ident}-thumb.webp', 'WEBP', quality=85, method=3)
            items.append({'id': ident, 'filename': name, 'sha256': sha(path), 'sizeBytes': path.stat().st_size,
                          'width': width, 'height': height, 'mediaType': Image.MIME[image.format]})
    metadata = {'schema': 'openbenchhub/image-set/v1', 'items': items, 'skippedFiles': skipped,
                'originalBytes': total, 'previewPolicy': 'EXIF_ORIENTED_WEBP_4096_Q95_V1'}
    (output / 'image-set-v1.json').write_text(json.dumps(metadata, ensure_ascii=False), 'utf-8')
    shutil.rmtree(assembled)
    return metadata

class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        if self.path != '/health':
            self.send_error(404); return
        self.send_response(200); self.end_headers(); self.wfile.write(b'OK')

    def do_POST(self):
        if self.path != '/process' or int(self.headers.get('Content-Length', '0')) > 1024:
            self.send_error(400); return
        try:
            payload = json.loads(self.rfile.read(int(self.headers['Content-Length'])))
            ident = payload['id']
            if not re.fullmatch(r'[0-9a-f-]{36}', ident):
                raise ValueError('无效上传编号')
            if not LOCK.acquire(blocking=False):
                self.send_response(503); self.end_headers(); return
            try:
                marker = ROOT / 'image-uploads' / ident / 'processor-result.json'
                marker.unlink(missing_ok=True)
                child = multiprocessing.get_context('spawn').Process(target=child_process, args=(ident,))
                child.start()
                child.join(840)
                if child.is_alive():
                    child.terminate(); child.join(5)
                    if child.is_alive(): child.kill(); child.join()
                    raise ValueError('图片处理超时，请减少图片数量或尺寸')
                if child.exitcode != 0 or not marker.exists():
                    raise ValueError('图片处理进程退出，可能超过内存限制，请减少图片尺寸')
                processed = json.loads(marker.read_text('utf-8'))
                if not processed['ok']:
                    raise ValueError(processed['message'])
                result = json.loads((ROOT / ident / 'image-set-v1.json').read_text('utf-8'))
            finally:
                LOCK.release()
            body, status = json.dumps(result, ensure_ascii=False).encode(), 200
        except Exception as ex:
            body, status = json.dumps({'message': str(ex)[:1800]}, ensure_ascii=False).encode(), 422
        self.send_response(status); self.send_header('Content-Type', 'application/json'); self.end_headers(); self.wfile.write(body)

if __name__ == '__main__':
    ThreadingHTTPServer(('0.0.0.0', 8090), Handler).serve_forever()
