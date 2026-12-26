"""Decoder regression checks; explicitly synthetic inputs in isolated temporary storage."""
import hashlib
import io
import json
from pathlib import Path
import tempfile
import unittest
import uuid
import zipfile
from PIL import Image
import worker


class DecoderTest(unittest.TestCase):
    def setUp(self):
        self.temp=tempfile.TemporaryDirectory();self.addCleanup(self.temp.cleanup)
        worker.ROOT=Path(self.temp.name).resolve()

    def png(self):
        out=io.BytesIO();Image.new('RGB',(12,20),'red').save(out,'PNG');return out.getvalue()

    def process(self,name,data):
        ident=str(uuid.uuid4());folder=worker.ROOT/'image-uploads'/ident;folder.mkdir(parents=True)
        (folder/'request.json').write_text(json.dumps({'files':[{'filename':name,'sizeBytes':len(data),'sha256':hashlib.sha256(data).hexdigest()}]}))
        (folder/'0-0.part').write_bytes(data)
        return ident,worker.process(ident)

    def test_three_hundred_images_zip_keeps_original_and_reports_ignored_files(self):
        raw=io.BytesIO()
        with zipfile.ZipFile(raw,'w') as z:
            for n in range(300):z.writestr(f'images/{n:04}.png',self.png())
            z.writestr('notes.txt','public fixture notes');z.writestr('__MACOSX/._a','metadata')
        data=raw.getvalue();ident,manifest=self.process('images.zip',data)
        self.assertEqual(len(manifest['items']),300);self.assertEqual(len(manifest['skippedFiles']),2)
        self.assertEqual(worker.sha(worker.ROOT/ident/'blob'),hashlib.sha256(data).hexdigest())

    def test_exif_is_oriented_only_in_previews_and_original_metadata_survives(self):
        out=io.BytesIO();exif=Image.Exif();exif[274]=6;exif[315]='SECRET-MODEL-FIXTURE'
        Image.new('RGB',(12,20),'blue').save(out,'JPEG',exif=exif)
        ident,manifest=self.process('original.jpg',out.getvalue());item=manifest['items'][0]
        original=worker.ROOT/ident/'expanded/original.jpg';display=worker.ROOT/ident/'images/image-0001.webp'
        self.assertEqual(item['sha256'],hashlib.sha256(out.getvalue()).hexdigest())
        self.assertIn(b'SECRET-MODEL-FIXTURE',original.read_bytes());self.assertNotIn(b'SECRET-MODEL-FIXTURE',display.read_bytes())
        with Image.open(display) as image:self.assertEqual(image.size,(20,12));self.assertFalse(image.getexif())

    def test_zip_traversal_and_symlink_are_rejected(self):
        for name,symlink in [('../escape.png',False),('link.png',True),('CON.png',False),('bad\x7f.png',False)]:
            out=io.BytesIO()
            with zipfile.ZipFile(out,'w') as z:
                info=zipfile.ZipInfo(name)
                if symlink:info.create_system=3;info.external_attr=(0o120777<<16)
                z.writestr(info,self.png())
            with self.assertRaises(ValueError):self.process('unsafe.zip',out.getvalue())
            self.assertFalse((worker.ROOT/'escape.png').exists())

    def test_corrupt_raster_and_animation_are_rejected(self):
        with self.assertRaises(Exception):self.process('bad.png',b'<html>not an image</html>')
        out=io.BytesIO();a=Image.new('RGB',(20,20),'red');b=Image.new('RGB',(20,20),'blue')
        a.save(out,'WEBP',save_all=True,append_images=[b],duration=100,loop=0)
        with self.assertRaisesRegex(ValueError,'动画'):self.process('animated.webp',out.getvalue())


if __name__=='__main__':unittest.main()
