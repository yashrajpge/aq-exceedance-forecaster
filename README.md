# aq-exceedance-forecaster

A Java service that predicts whether a station-day's PM2.5 mean will exceed
35 µg/m³, from the previous two weeks of that station's own history. Plain JDK,
no dependencies, no build tool: `javac` and `java` are the whole toolchain.

It is a trained logistic-regression model behind a JSON/HTTP endpoint, and the
committed model is reproducible byte for byte from the committed data.

## The result, up front

On held-out data, a one-line persistence rule beats the single static fit. That
is the finding, and it is in the table below rather than buried. A walk-forward
refit largely fixes it, and the section further down reports exactly how far it
gets and where it still falls short.

The model was trained on August and September and evaluated on October and
November. Across that boundary the exceedance base rate nearly doubled (0.268 to
0.498), which is the monsoon ending: PM2.5 rises after the rains. The model
never saw a high-prevalence month, so it learned a decision boundary that is
wrong for the holdout and its probabilities saturate near 1.

Held-out October to mid-December, 314 station-days, 166 exceedance days:

| forecast | AUC | avg precision | Brier | log loss | precision | recall |
| --- | --- | --- | --- | --- | --- | --- |
| logistic model | 0.842 | 0.846 | 0.3252 | 2.7541 | 0.591 | 1.000 |
| rule: yesterday > 35 | **0.933** | **0.920** | **0.0669** | **1.8479** | **0.939** | 0.934 |
| climatology (predict the base rate) | 0.500 | 0.447 | 0.2492 | 0.6915 | n/a | 0.000 |

Same three on the training months, where the model looks excellent and the rule
does not:

| forecast | AUC | avg precision | Brier | log loss | precision | recall |
| --- | --- | --- | --- | --- | --- | --- |
| logistic model | 0.954 | 0.920 | 0.0653 | 0.2235 | 0.829 | 0.810 |
| rule: yesterday > 35 | 0.874 | 0.660 | 0.0955 | 2.6399 | 0.829 | 0.810 |
| climatology | 0.500 | 0.157 | 0.1960 | 0.5808 | n/a | 0.000 |

The gap between those two tables is the whole lesson: a model that is 0.954 on
the months it was fitted on can still be worse than a rule of thumb on the month
after it.

### Why it loses

Air quality is strongly autocorrelated, so "tomorrow looks like today" is a hard
baseline, and in the holdout 224 of 237 days (94.5%) land on the same side of the
threshold as the day before. The model has the same information plus more, but it spends
its capacity on the wrong thing: the day-of-year sine/cosine terms have the two
largest weights (1.56 and 1.51 against 0.88 for yesterday's level), and with a
single-season training window they act as a season indicator rather than a
seasonal shape. Outside that window they push every day to the high side.

Calibration on the holdout, five equal-width bins:

| predicted bin | n | mean predicted | observed frequency |
| --- | --- | --- | --- |
| 0.0-0.2 | 18 | 0.106 | 0.000 |
| 0.2-0.4 | 7 | 0.311 | 0.000 |
| 0.4-0.6 | 12 | 0.481 | 0.000 |
| 0.6-0.8 | 15 | 0.711 | 0.000 |
| 0.8-1.0 | 185 | 0.981 | 0.638 |

The last row is the failure in one line: 185 of 237 days get a probability near
0.98 and 64% of them exceed. The ranking is still usable (AUC 0.915). The
probabilities are not.

## The fix: refit as you go

The static model above is one fit, held still for two months. A forecaster does
not have to work that way, so the repo now runs the evaluation that matches how
the model would be used: `backtest` refits on a window of past days, predicts
forward to the next refit, and never lets a fit see the day it predicts.

```
java -cp out exceedance.Main backtest --data data/daily.csv --model models/model.txt --split 2026-10-01
```

The default is fixed before any sweeping: trailing 60 days, refit every 7 days,
recency weights with a 30-day half-life. Same 314 held-out station-days as the
static table:

| forecast | AUC | avg precision | Brier | log loss | precision | recall | Brier skill vs rule |
| --- | --- | --- | --- | --- | --- | --- | --- |
| walk-forward refit | **0.968** | **0.966** | **0.0584** | **0.2305** | 0.914 | **0.964** | **+0.127** |
| static model | 0.842 | 0.846 | 0.3252 | 2.7541 | 0.591 | 1.000 | -3.863 |
| rule: yesterday > 35 | 0.933 | 0.920 | 0.0669 | 1.8479 | **0.939** | 0.934 | 0.000 |
| climatology | 0.500 | 0.447 | 0.2492 | 0.6915 | n/a | 1.000 | -2.726 |

Refitting recovers everything the static model lost. Log loss falls from 2.754
to 0.231 and Brier from 0.3252 to 0.0584, so the probabilities mean something
again instead of sitting near 1 for the whole holdout. On ranking it beats the
rule of thumb: AUC 0.968 against 0.933, average precision 0.966 against 0.920,
recall 0.964 against 0.934.

Brier skill against the rule is +0.127, so the refit now beats the one-line rule
on Brier as well. That was not true when the holdout stopped in November, where
the same comparison was -0.010; the December rows are what turned it, and the
forward-test section below shows the same thing on a window no fit had seen. The
rule still wins precision (0.939 against 0.914), so the honest summary is that
the refit is the better probability forecast and the rule is the more precise
alarm.

### Sensitivity

Same holdout, one setting changed at a time (`docs/backtest.md` has the full
table and the command):

| window | refit | half-life | AUC | Brier | Brier skill vs rule |
| --- | --- | --- | --- | --- | --- |
| 60 | 7 | 30 (default) | 0.964 | 0.0554 | -0.010 |
| 45 | 7 | 14 | 0.962 | 0.0575 | -0.048 |
| 90 | 7 | 45 | 0.966 | 0.0550 | -0.002 |
| 120 | 7 | uniform | 0.966 | 0.0554 | -0.010 |
| expanding | 7 | uniform | 0.966 | 0.0554 | -0.010 |
| 60 | **3** | 30 | 0.971 | 0.0473 | **+0.137** |

The window and the weighting barely matter: 120 trailing days and an expanding
window give the same numbers because the archive only holds 157 station-days
before the split, so both include all of it. The refit cadence is the setting
that matters. Refitting every 3 days beats the rule on Brier by 0.137.

That last row was found by looking at the holdout, so it is a hypothesis for a
forward test, not the model's measured performance. The default stays at 7 days
and the headline table stays at the default, which is why the +0.137 is in a
sensitivity table and not in the row above.

## What it predicts

For a station and a local date, the label is `daily mean PM2.5 > 35 µg/m³`. 35
is the US EPA 24-hour primary standard for PM2.5, chosen because it is a named
regulatory level rather than a quantile of this particular data. About 36% of
the committed station-days are above it, which is a workable positive rate for a
small dataset.

## Data

`data/daily.csv`, committed, one row per station-day:
`station,date,mean,samples`.

- Source: the keyless OpenAQ archive on S3 (`openaq-data-archive`), hourly
  `pm25` records rolled up to a daily mean.
- 478 station-days from 6 OpenAQ location ids (5631, 10537, 5607, 3409377,
  225671, 2960641), spanning 2026-08-01 to 2026-11-30.
- `samples` is the number of hourly values behind that day's mean, so a thin day
  is visible instead of silently averaged in.
- Gaps are real gaps in the archive. A missing day file is skipped, which is why
  some stations have fewer rows than their months have days.
- Regenerate with `node tools/fetch_daily.mjs`. No key, no account, no private
  data.

## Features

Seven, all built from days strictly before the target day, so nothing leaks:

| # | feature | what it is |
| --- | --- | --- |
| 0 | yesterday | previous day's mean |
| 1 | mean3 | mean of the previous 3 days |
| 2 | mean7 | mean of the previous 7 days |
| 3 | max7 | maximum of the previous 7 days |
| 4 | prior7 | mean of the 7 days before that (days -14 to -8) |
| 5 | sin(doy) | day-of-year sine |
| 6 | cos(doy) | day-of-year cosine |

A station-day is skipped unless 14 prior days exist, so every window is fully
populated rather than zero-filled. Features are standardised with the training
mean and standard deviation, and those constants live in the model file.

## Training protocol

- Chronological split, no shuffling: fit on every station-day before
  2026-10-01 (157 rows), evaluate on every station-day from 2026-10-01 (237
  rows). Days from the same station therefore sit on both sides, which is
  intentional: the question is whether the model transfers forward in time, not
  to an unseen station.
- Full-batch gradient descent, 4000 epochs, learning rate 0.5, L2 1e-3, zero
  initialisation, no randomness anywhere. The same input produces the same
  weights, and CI checks that the committed model still matches a fresh fit.
- Reported metrics come from `train`, so the numbers in this README are
  out-of-sample.

## Run it

```
javac -d out $(find src -name '*.java')
java -cp out exceedance.TestSuite
java -cp out exceedance.Main train --data data/daily.csv --model models/model.txt --threshold 35 --split 2026-10-01
java -cp out exceedance.Main serve --model models/model.txt --port 8080
```

Requires JDK 11 or newer. There is no `pom.xml` and nothing to download.

## API

`GET /health`

```json
{"status":"ok","threshold":35.0,"features":7}
```

`POST /score` takes either the seven features or the six named inputs they are
built from, and returns a probability and a verdict at 0.5:

```
curl -s -X POST localhost:8080/score \
  -d '{"yesterday":52.1,"mean3":48.0,"mean7":45.2,"max7":61.0,"prior7":38.4,"dayOfYear":300}'
{"probability":0.999643,"exceedance":true,"threshold":35.0}
```

```
curl -s -X POST localhost:8080/score -d '{"features":[12,14,15,13,11,0.0,1.0]}'
{"probability":1.000000,"exceedance":true,"threshold":35.0}
```

Bad input is a 400 with a message, never a dropped connection:

```
curl -s -o /dev/stderr -w '%{http_code}\n' -X POST localhost:8080/score -d '{"features":[1,2]}'
400
{"error":"expected 7 features, got 2"}
```

Those two scores are the miscalibration above, visible at the endpoint: a clean
low-PM day (around 12 µg/m³) still comes back as an exceedance, because the
seasonal terms dominate outside the training window.

## Tests

121 checks, no framework, one command. They cover CSV parsing and its rejection
of malformed rows, the feature windows and warmup, day-of-year arithmetic,
determinism of training, AUC/AP/Brier/precision/recall/calibration on hand-computed
cases, the model file round trip, request parsing including every rejection path,
and a real HTTP round trip against a server on an ephemeral port, plus the
backtest invariants: that a window holds only days before its boundary, that the
recency weights halve every half-life, that uniform weights reproduce plain
training exactly, and that no prediction comes from a fit that saw the day it
predicts.

## Limits

- 478 station-days across 6 stations and 4 months is small. Confidence intervals
  on these metrics would be wide, and none are quoted.
- The holdout is one season boundary, so the finding is "this model does not
  survive a prevalence shift", not "logistic regression cannot do this".
- Hourly rollup to a daily mean is unweighted, so a day with 3 hourly values
  counts the same as a day with 24. The `samples` column exists so a consumer
  can filter, and this model does not filter.
- The threshold is absolute, so a station that never approaches 35 contributes
  only negatives and a station that always exceeds contributes only positives.
  Both appear in this data.

## The other label policy

`exceedance.Main labels` also reports a station-relative label: each station-day
judged against its own 90th percentile from days before the split, so a station
that never approaches 35 µg/m³ still contributes a balanced mix. On the same
holdout it is much worse than the absolute label: AUC 0.682 against 0.842, log
loss 0.876 against 2.754 on the same rows. The thresholds come from August and
September while the holdout's relative prevalence is 0.583 against a training
prevalence of 0.134, so the same seasonal shift bites harder. `docs/labels.md`
has the numbers and the reasoning; the absolute label stays the default.

## Forward test on days nobody looked at

December data existed, so the archive was extended to 2026-12-18 and the model
was tested on 77 station-days it had never seen (555 station-days committed, up
from 478). On that window the walk-forward refit beats the persistence rule on
Brier for the first time: skill +0.303 at the default 7-day cadence and +0.344
when refitting every 3 days, against -2.625 for the static fit.

| forecast | AUC | Brier | log loss | precision | recall | Brier skill vs rule |
| --- | --- | --- | --- | --- | --- | --- |
| walk-forward, 7-day refit | **0.976** | 0.0724 | 0.2280 | 0.855 | **0.979** | +0.303 |
| walk-forward, 3-day refit | 0.974 | **0.0682** | **0.2111** | **0.865** | 0.938 | **+0.344** |
| static model | 0.909 | 0.3766 | 6.2261 | 0.623 | 1.000 | -2.625 |
| rule: yesterday > 35 | 0.889 | 0.1039 | 2.8708 | 0.917 | 0.917 | 0.000 |

The 3-day cadence, which the holdout sweep suggested, holds up in the same
direction but not decisively: 77 station-days and one 18-day window cannot
separate 0.0682 from 0.0724, so the default stays at 7 days. Dropping the
day-of-year terms costs about 0.013 AUC and 0.014 Brier skill, so they earn a
little rather than a lot once the model refits. `docs/forward-test.md` has the
protocol, both tables and the caveats.

## Does a station baseline rescue the relative label?

The relative label failed because the model had no way to say "this day is high
for this station". So the features got one: `--features baseline` replaces the two
day-of-year terms with the station's own trailing 30-day mean and yesterday's
ratio to it, same feature count, so the comparison is about content rather than
capacity.

It helps the absolute label a lot and the relative label not at all:

| label | features | AUC | avg precision | Brier | log loss |
| --- | --- | --- | --- | --- | --- |
| absolute: mean > 35 | seasonal | 0.842 | 0.846 | 0.3252 | 2.7541 |
| absolute: mean > 35 | **baseline** | **0.976** | **0.974** | **0.0658** | **0.2238** |
| station p90 | seasonal | 0.682 | 0.749 | 0.2754 | 0.8764 |
| station p90 | baseline | 0.564 | 0.715 | 0.4377 | 1.3865 |

A static fit with a regime anchor is a completely different model: Brier falls
from 0.3252 to 0.0658 and AUC rises from 0.842 to 0.976. But the relative label
gets worse, so its problem is not a missing baseline.

And once the model refits, the anchor stops mattering. On the December forward
window the walk-forward refit gets a Brier skill of +0.303 with seasonal
features, +0.295 with the baseline and +0.289 with the core five: all within
noise of each other. Refitting gives the model a current view of the regime, which
is what the baseline features provide for free to a frozen one.

So the committed model stays on the seasonal features, and the honest
recommendation for anyone who wants one static fit instead of a refit loop is to
use `--features baseline`. `docs/station-baseline.md` has both tables and the
protocol.

## What I would do next

The walk-forward refit above is done, and it did what it was supposed to do for
calibration. What is left is narrower:

- Repeat the forward test every month. One 18-day December window supports the
  3-day cadence but cannot establish it, and a rolling window would settle it.
- The day-of-year terms were measured: they are worth about 0.013 AUC once the
  model refits, so they stay, but they are no longer the dominant term they were
  in the static fit.
- Per-fit station thresholds in the backtest, so the relative label is judged by
  the same walk-forward protocol as the absolute one. Today it is only measured
  on the static split, where it loses badly.
