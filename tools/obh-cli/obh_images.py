"""Resumable image-set transport. Only bounded chunks enter memory; no image/code execution."""
from pathlib import Path
import hashlib
import json
import re
import time
import uuid
import zipfile
from urllib import request, error

CHUNK = 8 * 1024 * 1024
MAX_SET = 512 * 1024 * 1024

def digest_file(path):
    digest = hashlib.sha256()
    with Path(path).open('rb') as src:
        for block in iter(lambda: src.read(65536), b''):
            digest.update(block)
    return digest.hexdigest()

def image_files(path):
    path = Path(path)
    if path.is_symlink():
        raise ValueError('Image inputs cannot be symlinks')
    if path.is_dir():
        found = []
        for file in sorted(path.rglob('*')):
            if file.is_symlink():
                raise ValueError('Image folders cannot contain symlinks')
            if file.is_file() and file.suffix.lower() in ('.png', '.jpg', '.jpeg', '.webp'):
                found.append((file, file.relative_to(path).as_posix()))
    elif path.is_file():
        found = [(path, path.name)]
    else:
        raise ValueError('Image input is not a file or folder')
    if not 1 <= len(found) <= 500:
        raise ValueError('Select 1–500 images or one ZIP')
    descriptors, total = [], 0
    for file, name in found:
        if len(name) > 180 or any(p in ('', '.', '..') for p in name.split('/')) or '\\' in name or ':' in name:
            raise ValueError('Unsafe image path')
        size = file.stat().st_size
        limit = MAX_SET if len(found) == 1 and file.suffix.lower() == '.zip' else 25 * 1024 * 1024
        if not 0 < size <= limit:
            raise ValueError('Image file exceeds size limit: ' + name)
        if file.suffix.lower() not in ('.png', '.jpg', '.jpeg', '.webp', '.zip'):
            raise ValueError('Supported images: JPG, PNG, WebP, or ZIP')
        total += size
        if total > MAX_SET:
            raise ValueError('Image set exceeds 512 MiB')
        descriptors.append({'filename': name, 'sizeBytes': size, 'sha256': digest_file(file)})
    return found, descriptors

def source_signature(path):
    _, descriptors = image_files(path)
    return hashlib.sha256(json.dumps(descriptors, sort_keys=True, separators=(',', ':')).encode()).hexdigest()

def public_content_hashes(path):
    """Inspect public archives without materializing them, including ignored non-image entries."""
    path = Path(path)
    if path.is_file() and path.suffix.lower() == '.zip':
        with zipfile.ZipFile(path) as archive:
            entries = archive.infolist()
            if len(entries) > 2000 or sum(e.file_size for e in entries) > MAX_SET:
                raise ValueError('Image ZIP exceeds count or expanded-byte limit')
            for entry in entries:
                if entry.is_dir():
                    continue
                digest = hashlib.sha256()
                with archive.open(entry) as src:
                    for block in iter(lambda: src.read(65536), b''):
                        digest.update(block)
                yield digest.hexdigest()
    else:
        for file, _ in image_files(path)[0]:
            yield digest_file(file)

def upload_images(api, token, path, purpose, receipt_path):
    from obh_agent import json_request, write_json
    from obh_cli import transport
    path, receipt_path = Path(path), Path(receipt_path)
    files, descriptors = image_files(path)
    owner = json_request(api, '/api/v1/auth/me', token=token)['id']
    signature = source_signature(path)
    if receipt_path.exists():
        receipt = json.loads(receipt_path.read_text('utf-8'))
        if (receipt.get('api'), receipt.get('ownerId'), receipt.get('signature'), receipt.get('purpose')) != (api, owner, signature, purpose):
            raise ValueError('Image receipt belongs to changed files, another account, purpose or server')
    else:
        receipt = {'api': api, 'ownerId': owner, 'signature': signature, 'purpose': purpose, 'key': 'images-' + uuid.uuid4().hex}
        write_json(receipt_path, receipt)
    if 'uploadId' not in receipt:
        session = json_request(api, '/api/v1/image-uploads', 'POST', {'purpose': purpose, 'files': descriptors}, token, receipt['key'])
        receipt['uploadId'] = session['id']
        write_json(receipt_path, receipt)
    prefix = '/api/v1/image-uploads/' + receipt['uploadId']
    session = json_request(api, prefix, token=token)
    capabilities = json_request(api, '/api/v1/image-uploads/capabilities')
    if session['status'] == 'UPLOADING':
        known = {(p['fileIndex'], p['partNumber']): p['sha256'] for p in session['parts']}
        chunk = session['chunkBytes']
        for index, (file, _) in enumerate(files):
            with file.open('rb') as src:
                part = 0
                for block in iter(lambda: src.read(chunk), b''):
                    digest = hashlib.sha256(block).hexdigest()
                    if (index, part) in known:
                        if known[index, part] != digest:
                            raise ValueError('Source file changed; create a new upload')
                    else:
                        endpoint = prefix + f'/files/{index}/parts/{part}'
                        if capabilities.get('storage') == 'S3':
                            signed = json_request(api, endpoint + '/sign', 'POST', token=token)
                            from obh_cli import origin
                            origin(signed['url'])
                            # Never forward site credentials or follow redirects to object storage.
                            class NoRedirect(request.HTTPRedirectHandler):
                                def redirect_request(self, *args): return None
                            with request.build_opener(NoRedirect()).open(request.Request(signed['url'],data=block,headers=signed['headers'],method='PUT'),timeout=60) as response:
                                if response.status not in (200,204): raise ValueError('Object upload failed')
                            json_request(api, endpoint + '/confirm', 'POST', token=token)
                        else:
                            transport(api + endpoint, 'PUT', block, token, {'Content-Type': 'application/octet-stream'})
                    part += 1
        session = json_request(api, prefix + '/complete', 'POST', token=token)
    deadline = time.monotonic() + 1000
    while session['status'] in ('QUEUED', 'PROCESSING') and time.monotonic() < deadline:
        time.sleep(2)
        session = json_request(api, prefix, token=token)
    if session['status'] != 'READY' or not session.get('asset'):
        raise ValueError(session.get('error') or 'Images still processing; rerun the same command with its receipt')
    receipt['assetId'] = session['asset']['id']
    write_json(receipt_path, receipt)
    return session['asset']

def stream_download(url, target, size, digest):
    from obh_cli import SameOriginRedirect
    target = Path(target)
    if target.exists():
        if target.stat().st_size == size and digest_file(target) == digest:
            return
        raise ValueError('Existing resource differs: ' + str(target))
    target.parent.mkdir(parents=True, exist_ok=True)
    partial = target.with_suffix(target.suffix + '.part')
    start = partial.stat().st_size if partial.exists() else 0
    if start > size:
        raise ValueError('Partial download is larger than the frozen resource')
    headers = {'User-Agent': 'OpenBenchHub-CLI/0.5', 'Accept-Encoding': 'identity'}
    if start and start < size:
        headers['Range'] = f'bytes={start}-'
    if start < size:
        with request.build_opener(SameOriginRedirect()).open(request.Request(url, headers=headers), timeout=60) as response:
            append = response.status == 206 and start > 0
            if append and not response.headers.get('Content-Range', '').startswith(f'bytes {start}-'):
                raise ValueError('Unexpected resource range')
            total = start if append else 0
            with partial.open('ab' if append else 'wb') as dest:
                for block in iter(lambda: response.read(65536), b''):
                    total += len(block)
                    if total > size:
                        raise ValueError('Resource exceeds frozen size')
                    dest.write(block)
    if partial.stat().st_size != size or digest_file(partial) != digest:
        raise ValueError('Resource size or SHA-256 mismatch; remove its .part file before retrying if corrupted')
    partial.replace(target)

def command(args):
    from obh_agent import api_origin, get_token
    api = api_origin(args.api)
    source = Path(args.source).resolve()
    result = upload_images(api, get_token(api), source, args.purpose, source.parent / (source.name + '.image-upload-receipt.json'))
    print(json.dumps(result, ensure_ascii=False, indent=2))

def add_commands(commands):
    parser = commands.add_parser('images', help='Upload a resumable image set (images, folder or ZIP)')
    parser.add_argument('source')
    parser.add_argument('--api', required=True)
    parser.add_argument('--purpose', choices=['RESOURCE', 'SUBMISSION'], default='SUBMISSION')
    parser.set_defaults(action=command)
