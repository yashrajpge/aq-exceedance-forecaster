# Walk-forward backtest

The static evaluation in the README fits once on everything before 2026-10-01
and predicts the whole holdout. That is what the committed model does, and it is
why its probabilities saturate: the exceedance base rate nearly doubled across
the monsoon boundary and a single fit cannot follow it.

This note records the walk-forward evaluation, which is the shape a deployed
forecaster would use, and the numbers behind the README's "The fix: refit as you
go" section.

## Protocol

- Data: `data/daily.csv`, 478 station-days, 6 OpenAQ location ids, 2026-08-01 to
  2026-11-30.
- Holdout: every station-day from 2026-10-01 onward, 237 rows, prevalence 0.498.
- For each refit boundary: train on the days strictly before it, inside the
  trailing window, with recency weights; then predict every station-day from the
  boundary to the day before the next boundary.
- A boundary with fewer than 30 training rows, or with only one class, is
  skipped rather than fitted.
- Default config, fixed before any sweeping: trailing 60 days, refit every 7
  days, recency half-life 30 days, 2000 epochs, learning rate 0.5, L2 1e-3. That
  is 9 fits over the 61-day holdout.
- No randomness anywhere: the same data and config reproduce the same
  probabilities, which `TestSuite` asserts.

```
java -cp out exceedance.Main backtest --data data/daily.csv --model models/model.txt --split 2026-10-01
```

```
== walk-forward backtest
config: trailing 60 days, refit every 7 days, half-life 30 days, 9 fits
station-days: 237, exceedance prevalence: 0.498 (118 positives)
forecast                     AUC      AP   Brier logLoss    prec  recall BSS vs rule
walk-forward model         0.964   0.949  0.0554  0.2365   0.919   0.958   -0.010
static model               0.915   0.907  0.3085  1.6260   0.578   1.000   -4.625
rule: yesterday>x          0.945   0.919  0.0549  1.5156   0.949   0.941    0.000
climatology                0.500   0.420  0.2500  0.6931     NaN   0.000   -3.558
leakage check: all 237 predictions come from a fit whose last training day is earlier than the day it predicts; earliest training day used was 2026-09-30
```

`BSS vs rule` is `1 - Brier / Brier_rule`. Zero means as good as the rule of
thumb, positive means better, negative means worse.

## What the numbers say

The refit fixes calibration, which was the documented failure. Log loss falls
from 1.626 to 0.237 and Brier from 0.3085 to 0.0554, so the probability is
usable again rather than pinned near 0.98. Ranking improves too: AUC 0.964
against the static 0.915 and the rule's 0.945.

It does not beat the rule on Brier. The skill score against the rule is -0.010,
and precision is 0.919 against 0.949. On this holdout, the one-line rule remains
as good a probability forecast as the model, and better on precision, while the
model wins the ordering and the recall.

## The leakage check

Every prediction carries the last date its fit saw. The report refuses to print
if any prediction's training set includes the day being predicted, and the test
suite asserts the same invariant directly. This caught a real bug while the
backtest was being written: the first version recorded the refit boundary as the
"fit date", which equals the first day it predicts, so the check fired on the
boundary itself. The fit was correct; the label was not. Recording the last
training day instead makes the invariant the one that matters: `fittedThrough <
date` for every prediction.

## Sensitivity

Same holdout, one setting changed at a time:

| window | refit | half-life | AUC | Brier | log loss | Brier skill vs rule |
| --- | --- | --- | --- | --- | --- | --- |
| 60 | 7 | 30 (default) | 0.964 | 0.0554 | 0.2365 | -0.010 |
| 45 | 7 | 14 | 0.962 | 0.0575 | 0.2504 | -0.048 |
| 90 | 7 | 45 | 0.966 | 0.0550 | 0.2281 | -0.002 |
| 60 | 3 | 30 | 0.971 | 0.0473 | 0.2054 | +0.137 |
| 120 | 7 | uniform | 0.966 | 0.0554 | 0.2261 | -0.010 |
| expanding | 7 | uniform | 0.966 | 0.0554 | 0.2261 | -0.010 |

The window and the weighting are close to irrelevant here, and 120 trailing days
and an expanding window give identical numbers because the archive holds only
157 station-days before the split, so both use all of it. The refit cadence is
the setting that matters.

The 3-day row is the best number in the file and it must not be read as the
model's performance: it was found by looking at this holdout. It is a hypothesis
for a forward test on days this project has not seen. The default stays at 7 days
and the README's headline row stays at the default.

## Cutting the window: `--start` and `--end`

Issue #1 asks for a forward test on days the sweep never saw. `backtest` takes
the window explicitly, so pointing it past the last day this project has looked
at changes which rows are scored and nothing else:

```
java -cp out exceedance.Main backtest --data data/daily.csv --model models/model.txt \
  --split 2026-10-01 --start 2026-11-01 --end 2026-11-30
```

November alone, still inside the data the project has already seen, is 107
station-days with a prevalence of 0.682:

```
config: trailing 60 days, refit every 7 days, half-life 30 days, 5 fits
station-days: 107, exceedance prevalence: 0.682 (73 positives)
forecast                     AUC      AP   Brier logLoss    prec  recall BSS vs rule
walk-forward model         0.961   0.971  0.0572  0.2337   0.945   0.945   -0.020
static model               0.915   0.952  0.3054  2.2573   0.682   1.000   -4.446
```

That is a narrower slice of the same holdout, not a forward test: it is here to
show the flag works and to give the numbers a forward run can be compared
against. The refit still beats the static fit on every column except recall, and
is still a hair behind the rule on Brier.

An invalid window (`--start` after `--end`) exits with status 2 rather than
printing a table over an empty set.

`--drop-seasonal` fits the same model without the two day-of-year features. The
committed model has seven features, so the static row is omitted in that mode
rather than scored against a different model; the fit takes its feature count
from the samples, which is what makes a five-feature run possible at all.
