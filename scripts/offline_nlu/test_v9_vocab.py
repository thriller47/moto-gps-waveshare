import unittest
from types import SimpleNamespace
from v9_vocab import check_vocab


class Tokenizer:
    def __init__(self, vocab):
        self.vocab = vocab
        self.all_special_ids = [0, 1]
        self.pad_token_id = 0

    def get_vocab(self):
        return self.vocab

    def __len__(self):
        return len(self.vocab)


def encoder(rows=8, configured=8, positions=512, pad=0):
    config = SimpleNamespace(vocab_size=configured, hidden_size=4,
                             max_position_embeddings=positions, pad_token_id=pad)
    return SimpleNamespace(config=config, get_input_embeddings=lambda: SimpleNamespace(
        weight=SimpleNamespace(shape=(rows, 4))))


class VocabTests(unittest.TestCase):
    def setUp(self):
        self.tok = Tokenizer({'[PAD]': 0, '[UNK]': 1, 'alba': 5})

    def test_extra_embedding_rows_allowed(self):
        result = check_vocab(encoder(), self.tok, observed_ids=[0, 1, 5])
        self.assertEqual(result['unused_embedding_rows'], 5)
        self.assertEqual(result['max_token_id'], 5)

    def test_equal_cardinality_not_sufficient(self):
        tok = Tokenizer({'[PAD]': 0, '[UNK]': 1, 'alba': 3})
        with self.assertRaisesRegex(ValueError, 'outside embedding'):
            check_vocab(encoder(rows=3, configured=3), tok)

    def test_negative_id(self):
        self.tok.vocab['bad'] = -1
        with self.assertRaisesRegex(ValueError, 'outside embedding'):
            check_vocab(encoder(), self.tok)

    def test_embedding_config_mismatch(self):
        with self.assertRaisesRegex(ValueError, 'Embedding/config mismatch'):
            check_vocab(encoder(rows=9), self.tok)

    def test_special_and_padding(self):
        with self.assertRaisesRegex(ValueError, 'Padding mismatch'):
            check_vocab(encoder(pad=1), self.tok)
        self.tok.all_special_ids.append(7)
        with self.assertRaisesRegex(ValueError, 'Invalid special'):
            check_vocab(encoder(), self.tok)

    def test_positions_and_observed_ids(self):
        with self.assertRaisesRegex(ValueError, 'Insufficient positions'):
            check_vocab(encoder(positions=64), self.tok)
        with self.assertRaisesRegex(ValueError, 'absent from tokenizer'):
            check_vocab(encoder(), self.tok, observed_ids=[7])


if __name__ == '__main__':
    unittest.main()
