"""Pure training schedule for pinned reduced-corpus experiments."""
from math import ceil
from build_unified_v9 import require
from prepare_v9f3 import PINS

BASELINE_ROWS = 17729
EPOCHS = 3
EFFECTIVE_BATCH = 16


def train_spec(size, budget, baseline_pin):
    if size is None:
        require(budget == 'epochs', 'Matched budget requires a reduced corpus')
        return baseline_pin, BASELINE_ROWS
    require(size in PINS and budget in ('epochs','matched'), 'Invalid reduced corpus/budget')
    return PINS[size], size


def validation_updates(rows, budget):
    require(rows > 0 and budget in ('epochs','matched'), 'Invalid training schedule')
    steps = ceil((BASELINE_ROWS if budget=='matched' else rows)/EFFECTIVE_BATCH)
    return [steps*i for i in range(1,EPOCHS+1)]


def slices(rows, start, end):
    """Split a half-open global update interval at shuffled data-pass boundaries.
    Each result is (one-based data pass, first group, exclusive last group).
    """
    require(rows>0 and 0<=start<end,'Invalid update interval')
    steps=ceil(rows/EFFECTIVE_BATCH)
    while start<end:
        epoch, offset=divmod(start,steps)
        stop=min(steps,offset+end-start)
        yield epoch+1,offset,stop
        start+=stop-offset
