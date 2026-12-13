import contextlib
import hashlib
import io
from pathlib import Path
import runpy
import sys
import tempfile
from types import SimpleNamespace
import unittest
from unittest.mock import MagicMock, patch

import numpy as np
from PIL import Image

from src import image_indexer as indexer, search_engine
from src.query_validation import TOO_SHORT, UNRECOGNIZED, query_error


class Tensor:
    """Minimal CPU tensor interface used by feature_vector."""
    def __init__(self, values):
        self.values = np.array(values, dtype=np.float32)
        self.shape = self.values.shape

    def detach(self):
        return self

    def float(self):
        return self

    def cpu(self):
        return self

    def numpy(self):
        return self.values


class PipelineTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.gallery = Path(tmp.name) / "gallery"
        self.gallery.mkdir()
        self.index = Path(tmp.name) / "fixture.npz"
        for i in range(3):
            self.photo(f"{i}.png", (100, i * 10, 1))
        processor = MagicMock()
        processor.side_effect = lambda images, **kw: SimpleNamespace(
            to=lambda device: {"rgb": images.getpixel((0, 0))})
        self.model = MagicMock()
        self.model.visual_projection.out_features = 3
        self.model.config.projection_dim = 3
        self.model.get_image_features.side_effect = lambda rgb: Tensor([rgb])
        clip = (self.model, processor, "cpu")
        self.enterContext(patch.object(indexer, "load_clip", return_value=clip))
        self.enterContext(patch.object(search_engine, "load_clip", return_value=clip))
        torch = SimpleNamespace(Tensor=Tensor, no_grad=contextlib.nullcontext)
        self.enterContext(patch.dict(sys.modules, torch=torch))
        self.args = SimpleNamespace(data_dir=self.gallery, index_file=self.index,
                                    status=False, rebuild=False)

    def photo(self, name, rgb):
        Image.new("RGB", (3, 3), rgb).save(self.gallery / name)

    def update(self):
        with contextlib.redirect_stdout(io.StringIO()):
            indexer.update_index(self.args)

    def records(self):
        with np.load(self.index, allow_pickle=False) as archive:
            return dict(zip(map(Path, archive["image_paths"]),
                            zip(archive["hashes"], archive["embeddings"])))

    def test_initial_index(self):
        self.update()
        records = self.records()
        self.assertEqual(set(records), set(self.gallery.glob("*.png")))
        self.assertEqual(len(records), 3)
        for path, (digest, row) in records.items():
            self.assertEqual(digest, hashlib.sha256(path.read_bytes()).hexdigest())
            self.assertEqual(row.dtype, np.float32)
            self.assertAlmostEqual(float(np.linalg.norm(row)), 1, places=6)

    def test_incremental_changes(self):
        self.update()
        original = self.records()
        self.photo("3.png", (10, 20, 30))
        self.update()
        self.assertEqual(len(self.records()), 4)
        self.photo("1.png", (1, 2, 3))
        self.update()
        path = self.gallery / "1.png"
        self.assertNotEqual(self.records()[path][0], original[path][0])
        self.assertFalse(np.allclose(self.records()[path][1], original[path][1]))
        moved = (self.gallery / "0.png").rename(self.gallery / "renamed.png")
        (self.gallery / "2.png").unlink()
        with patch.object(indexer, "load_clip", side_effect=AssertionError("unexpected encode")):
            self.update()
        current = self.records()
        self.assertEqual(set(current), {path, moved, self.gallery / "3.png"})
        np.testing.assert_array_equal(current[moved][1], original[self.gallery / "0.png"][1])
        self.assertEqual(self.model.get_image_features.call_count, 5)

    def test_streamlit_and_engine_order(self):
        self.update()
        ui = MagicMock()
        ui.cache_resource.side_effect = lambda **kw: lambda fn: fn
        ui.columns.side_effect = lambda spec: [MagicMock() for _ in range(
            spec if isinstance(spec, int) else len(spec))]
        ui.text_input.return_value = "dog"
        ui.slider.return_value = 3
        shown = []
        ui.image.side_effect = lambda photo, **kw: shown.append(str(photo.filename))
        with patch.object(search_engine, "INDEX_FILE", self.index), patch.dict(sys.modules, streamlit=ui):
            with patch.object(search_engine.SemanticSearchEngine, "generate_text_embedding",
                              return_value=np.array([1, 0, 0], np.float32)) as encode:
                ranked = search_engine.SemanticSearchEngine(self.index).search("dog", 20)
                runpy.run_path(str(Path(indexer.__file__).resolve().parents[1] / "app.py"))
        self.assertEqual(len(ranked), 3)
        self.assertEqual(shown, [r["image_path"] for r in ranked])
        self.assertEqual([call.args for call in encode.call_args_list],
                         [("a high-quality photo of dog",)] * 2)

    def test_invalid_queries_skip_encoding(self):
        self.update()
        engine = search_engine.SemanticSearchEngine(self.index)
        tokenizer = engine.processor.tokenizer
        tokenizer.get_vocab.return_value = {"dog</w>": 1, "mountain</w>": 2}
        with patch.object(engine, "generate_text_embedding") as encode:
            for query in ("d", " ab ", "a!", "aqewsz", "asdfgh", "hhhhhh", "@#$%", "qwerty", "abcde", "asd"):
                with self.subTest(query=query):
                    expected = TOO_SHORT if len(query.strip()) < 3 else UNRECOGNIZED
                    self.assertEqual(query_error(query, tokenizer), expected)
                    self.assertEqual(engine.search(query), [])
                    self.assertEqual(engine.search(query, filter_matches=True), [])
            encode.assert_not_called()
        for query in ("dog", "a mountain", "elephnt", "sunsett", "WhatsApp", "Kaziranga"):
            self.assertIsNone(query_error(query, tokenizer), query)

    def test_gallery_hides_weak_and_background_only_matches(self):
        self.update()
        engine = search_engine.SemanticSearchEngine(self.index)
        vectors = {
            "a snake in space": [0.27, 0, 0],
            "a snake": [0.18, 0, 0],
            "space": [0.30, 0, 0],
            "a faint object": [0.21, 0, 0],
            "a possible match": [0.24, 0, 0],
        }
        with patch.object(engine, "generate_text_embedding", side_effect=vectors.__getitem__):
            self.assertTrue(engine.search("a snake in space"))
            self.assertEqual(engine.search("a snake in space", filter_matches=True), [])
            self.assertEqual(engine.search("a faint object", filter_matches=True), [])
            self.assertEqual(len(engine.search("a possible match", filter_matches=True)), 1)
            vectors["a snake"] = [0.28, 0, 0]
            self.assertTrue(engine.search("a snake in space", filter_matches=True))
            vectors["a snake in space"] = [0.24, 0, 0]
            self.assertEqual(engine.search("a snake in space", filter_matches=True), [])

    def test_failures_preserve_index(self):
        self.update()
        before = self.index.read_bytes()
        with patch.object(self.args, "data_dir", self.gallery / "absent"):
            with self.assertRaisesRegex(ValueError, "missing"):
                self.update()
        self.assertEqual(self.index.read_bytes(), before)
        self.photo("3.png", (1, 1, 1))
        with patch.object(indexer.os, "replace", side_effect=OSError("failed swap")):
            with self.assertRaisesRegex(OSError, "failed swap"):
                self.update()
        self.assertEqual(self.index.read_bytes(), before)
        self.assertEqual(list(self.index.parent.glob("*.npz")), [self.index])
        self.index.write_bytes(b"corrupt")
        with self.assertRaisesRegex(ValueError, "Cannot read index"):
            self.update()
        self.assertEqual(self.index.read_bytes(), b"corrupt")
