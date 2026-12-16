# aq-exceedance-forecaster

A Java service that predicts whether a station-day's PM2.5 mean will exceed
35 µg/m³, from the previous two weeks of that station's own history. Plain JDK,
no dependencies, no build tool: `javac` and `java` are the whole toolchain.

It is a trained logistic-regression model behind a JSON/HTTP endpoint, and the
committed model is reproducible byte for byte from the committed data.

## The result, up front

On held-out data, a one-line persistence rule beats the trained model. That is
the finding, and it is in the table below rather than buried.

The model was trained on August and September and evaluated on October and
November. Across that boundary the exceedance base rate nearly doubled (0.268 to
0.498), which is the monsoon ending: PM2.5 rises after the rains. The model
never saw a high-prevalence month, so it learned a decision boundary that is
wrong for the holdout and its probabilities saturate near 1.

Held-out October-November, 237 station-days, 118 exceedance days:

| forecast | AUC | avg precision | Brier | log loss | precision | recall |
| --- | --- | --- | --- | --- | --- | --- |
| logistic model | 0.915 | 0.907 | 0.3085 | 1.6260 | 0.578 | 1.000 |
| rule: yesterday > 35 | **0.945** | 0.900 | **0.0549** | **1.5156** | 0.949 | 0.941 |
| climatology (predict the base rate) | 0.500 | 0.328 | 0.2500 | 0.6931 | n/a | 0.000 |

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

56 checks, no framework, one command. They cover CSV parsing and its rejection
of malformed rows, the feature windows and warmup, day-of-year arithmetic,
determinism of training, AUC/AP/Brier/precision/recall/calibration on hand-computed
cases, the model file round trip, request parsing including every rejection path,
and a real HTTP round trip against a server on an ephemeral port.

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

## What I would do next

The honest fix for the failure above is not a bigger model. It is to stop
assuming a stationary base rate: refit on a trailing window and evaluate
walk-forward, or weight recent days more heavily, so the model tracks the season
instead of memorising it. The seasonal terms should then earn their weights or
be dropped. Neither is done here, and the README says so because the current
numbers are the ones that were measured.
