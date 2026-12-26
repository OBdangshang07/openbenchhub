import hashlib
import json
from pathlib import Path
import tempfile
import threading
import unittest
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from unittest.mock import patch
import zipfile
import obh_agent
import obh_images


class MultimodalTest(unittest.TestCase):
    def setUp(self):
        temp=tempfile.TemporaryDirectory();self.addCleanup(temp.cleanup);self.root=Path(temp.name).resolve()

    def test_folder_descriptor_hashes_unicode_images_and_excludes_other_files(self):
        (self.root/'图片.png').write_bytes(b'synthetic fixture')
        (self.root/'private.json').write_text('private fixture')
        files,items=obh_images.image_files(self.root)
        self.assertEqual([i['filename'] for i in items],['图片.png'])
        self.assertEqual(items[0]['sha256'],hashlib.sha256(b'synthetic fixture').hexdigest())
        signature=obh_images.source_signature(self.root)
        files[0][0].write_bytes(b'changed fixture')
        self.assertNotEqual(signature,obh_images.source_signature(self.root))

    def test_large_image_rejected_without_reading_all_bytes(self):
        path=self.root/'large.png'
        with path.open('wb') as f:f.truncate(26*1024*1024)
        with self.assertRaisesRegex(ValueError,'size limit'):obh_images.image_files(path)

    def test_archive_inspects_nonimage_private_answer_contents(self):
        path=self.root/'images.zip'
        with zipfile.ZipFile(path,'w') as z:z.writestr('a.png',b'fixture');z.writestr('private/answer.json',b'secret')
        self.assertIn(hashlib.sha256(b'secret').hexdigest(),list(obh_images.public_content_hashes(path)))

    def test_understanding_authoring_uses_streamed_resources_and_private_key(self):
        (self.root/'inputs').mkdir();(self.root/'inputs/a.png').write_bytes(b'fixture')
        (self.root/'key.json').write_text(json.dumps({'answers':{'case-0001':['red']},'caseSensitive':False}))
        path=self.root/'authoring.json'
        data={'schema':'openbenchhub/authoring/v1','spec':{'title':'Synthetic fixture','category':'MULTIMODAL','prompt':'Describe','vision':{'task':'IMAGE_UNDERSTANDING','datasetMode':'PER_IMAGE'},'evaluation':{'mode':'IMAGE_ANSWERS'}},'resources':['inputs'],'imageKeyFile':'key.json'}
        path.write_text(json.dumps(data));package,files,private=obh_agent.validate_authoring(path)
        self.assertEqual(package['spec']['output']['kind'],'TEXT');self.assertIsNone(files[0][2]);self.assertIn('imageKeyFile',private)
        with zipfile.ZipFile(self.root/'public.zip','w') as z:z.writestr('a.png',b'fixture');z.writestr('answer.json',(self.root/'key.json').read_bytes())
        data['resources']=['public.zip'];path.write_text(json.dumps(data))
        with self.assertRaisesRegex(ValueError,'private answer'):obh_agent.validate_authoring(path)

    def test_changed_account_receipt_prevents_upload(self):
        image=self.root/'a.png';image.write_bytes(b'fixture');receipt=self.root/'receipt.json'
        receipt.write_text(json.dumps({'api':'http://localhost:8888','ownerId':'another','purpose':'RESOURCE','signature':obh_images.source_signature(image)}))
        with patch.object(obh_agent,'json_request',return_value={'id':'owner'}) as call:
            with self.assertRaisesRegex(ValueError,'another account'):obh_images.upload_images('http://localhost:8888','fixture-token',image,'RESOURCE',receipt)
            self.assertEqual(call.call_count,1)

    def test_actual_http_range_resume_verifies_hash_and_never_overwrites_completed_resource(self):
        payload=b'isolated streaming fixture'*5000;requests=[]
        class Handler(BaseHTTPRequestHandler):
            def do_GET(self):
                requested=self.headers.get('Range');requests.append(requested);start=int(requested[6:-1]) if requested else 0
                self.send_response(206 if requested else 200)
                if requested:self.send_header('Content-Range',f'bytes {start}-{len(payload)-1}/{len(payload)}')
                self.send_header('Content-Length',str(len(payload)-start));self.end_headers();self.wfile.write(payload[start:])
            def log_message(self,*args):pass
        server=ThreadingHTTPServer(('127.0.0.1',0),Handler);thread=threading.Thread(target=server.serve_forever,daemon=True);thread.start()
        try:
            target=self.root/'download.zip';target.with_suffix('.zip.part').write_bytes(payload[:128])
            url=f'http://127.0.0.1:{server.server_port}/images'
            obh_images.stream_download(url,target,len(payload),hashlib.sha256(payload).hexdigest())
            self.assertEqual(requests,['bytes=128-']);self.assertEqual(target.read_bytes(),payload)
            with self.assertRaisesRegex(ValueError,'differs'):obh_images.stream_download(url,target,len(payload),'0'*64)
            self.assertEqual(target.read_bytes(),payload)
        finally:server.shutdown();server.server_close();thread.join()


if __name__=='__main__':unittest.main()
