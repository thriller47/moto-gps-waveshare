"""Validate token IDs against the actual encoder embedding table."""


def check_vocab(encoder, tokenizer, max_length=128, observed_ids=()):
    config = encoder.config
    rows, width = map(int, encoder.get_input_embeddings().weight.shape)
    vocab = tokenizer.get_vocab()
    ids = set(vocab.values())
    special = list(tokenizer.all_special_ids) + [tokenizer.pad_token_id]
    if rows != config.vocab_size or width != config.hidden_size:
        raise ValueError(f'Embedding/config mismatch: actual={rows}x{width}, config={config.vocab_size}x{config.hidden_size}')
    if config.max_position_embeddings < max_length:
        raise ValueError(f'Insufficient positions: {config.max_position_embeddings} < {max_length}')
    if not ids or any(type(i) is not int or not 0 <= i < rows for i in ids):
        bad = [(t, i) for t, i in vocab.items() if type(i) is not int or not 0 <= i < rows]
        raise ValueError(f'Vocabulary IDs outside embedding table ({rows} rows): {bad[:10]}')
    if any(type(i) is not int or i not in ids for i in special):
        raise ValueError(f'Invalid special/padding IDs: {special}')
    if config.pad_token_id is not None and config.pad_token_id != tokenizer.pad_token_id:
        raise ValueError(f'Padding mismatch: config={config.pad_token_id}, tokenizer={tokenizer.pad_token_id}')
    if any(type(i) is not int or i not in ids for i in observed_ids):
        raise ValueError('Corpus emitted IDs absent from tokenizer vocabulary')
    return dict(embedding_rows=rows, tokenizer_length=len(tokenizer), vocab_entries=len(vocab),
                unique_token_ids=len(ids), min_token_id=min(ids), max_token_id=max(ids),
                unused_embedding_rows=rows-len(ids), pad_token_id=tokenizer.pad_token_id)
