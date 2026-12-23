# Label policies

The label has always been absolute: a station-day exceeds when its mean is above
35 µg/m³, the US EPA 24-hour standard. Issue #2 asked for a second policy,
station-relative, because an absolute level makes the task partly a station
identification problem.

## What was built

`exceedance.Main labels` reports both policies side by side on the same data,
features and protocol. The station-relative threshold is each station's own
90th percentile of daily means, computed only from days before the split, so
nothing in the threshold comes from the holdout.

```
java -cp out exceedance.Main labels --data data/daily.csv --split 2026-10-01
```

```
station 90.0th percentile from days before 2026-10-01:
  10537=21.4, 225671=21.7, 2960641=17.6, 3409377=33.5, 5607=12.3, 5631=57.5

== absolute: mean > 35.0
train 157 rows, prevalence 0.268; holdout 237 rows, prevalence 0.498
forecast                   AUC      AP   Brier logLoss
logistic model           0.915   0.907  0.3085  1.6260
climatology              0.500   0.328  0.2500  0.6931

== station p90
train 157 rows, prevalence 0.134; holdout 237 rows, prevalence 0.527
forecast                   AUC      AP   Brier logLoss
logistic model           0.666   0.750  0.2865  0.8159
climatology              0.500   0.434  0.2492  0.6916
```

## What it shows

The station-relative label makes the static model much worse: AUC 0.666 against
0.915, average precision 0.750 against 0.907, log loss 0.816 against 1.626. It
is close to climatology on Brier (0.2865 against 0.2492), which is another way of
saying the model has almost nothing to add.

Two things explain it, and neither is a bug in the relabelling:

- The thresholds come from August and September. The holdout's prevalence under
  the relative policy is 0.527 against a training prevalence of 0.134, so October
  and November days are far above their stations' pre-October 90th percentiles.
  That is the same monsoon shift that broke the absolute static fit, but sharper,
  because a percentile threshold is defined by a season.
- The label now varies by station in a way the features do not encode. The seven
  features describe the station's own recent levels, which is enough to say "this
  day is high for this station" only if the model can compare against something
  station-specific. It has no station identity and no station-level baseline.

The honest conclusion: the relative label needs the walk-forward refit to have
any chance, and probably needs a station baseline feature. The absolute policy
stays the default, and the committed model is still the absolute one.

That baseline was built and measured afterwards: see `station-baseline.md`. It
turns the absolute label into a much better static model (Brier 0.3252 to 0.0658)
and makes the relative label worse, so the second half of the guess was wrong.

## What is not done

- The backtest still uses absolute labels. Per-fit station thresholds would need
  the day series inside `Backtest.run`; that is the next step, tracked in the
  repo's issues.
- A station-relative model cannot be served as it stands: the model file has one
  `threshold` line, not a table of per-station levels.

## A rolling threshold, and what it fixes

The frozen percentile has a defect that is not about the model: it is computed
once, from the days before the split, and then applied to a later season. On the
committed data the relative label is 0.134 positive in the 157 training
station-days and 0.583 in the 314 held-out ones. A model cannot be judged on a
label whose base rate moves by a factor of four between the two sides of the
split.

`--rolling N` labels each station-day against the p90 of that station's trailing
N days, using only days strictly before the day itself:

```
java -cp out exceedance.Main labels --data data/daily.csv --split 2026-10-01 --rolling 30
```

| label | prevalence train | prevalence holdout | AUC | AP | Brier | log loss |
| --- | --- | --- | --- | --- | --- | --- |
| station p90, frozen | 0.134 | 0.583 | 0.682 | 0.749 | 0.2754 | 0.8764 |
| station p90, rolling 30d | 0.255 | 0.217 | 0.654 | 0.396 | **0.1636** | **0.5208** |
| absolute: mean > 35 | 0.268 | 0.529 | 0.842 | 0.846 | 0.3252 | 2.7541 |

The drift is gone: 0.255 against 0.217 instead of 0.134 against 0.583. Brier and
log loss improve by a third, and the model now beats climatology on Brier
(0.1636 against 0.1697) instead of losing to it badly. AUC does not improve, and
that is the honest limit of this change: the rolling label is a well-posed
question that this feature set answers no better than the frozen one did, at
about 0.65.

So the relative label is no longer broken, and it is still much weaker than the
absolute label, which reaches 0.842 with the same features on the same rows. The
default stays absolute. `--rolling` exists so the relative policy can be
evaluated on a label that means the same thing on both sides of the split, and
`docs/station-baseline.md` is the reason not to expect the feature sets to close
the remaining gap.
