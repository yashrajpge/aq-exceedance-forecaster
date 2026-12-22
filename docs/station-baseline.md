# A station baseline, and what it does to the two labels

`docs/labels.md` closed with a diagnosis: the station-relative label failed
because the seven features describe a station's recent levels but nothing about
its own long-run regime, so the model had no way to say "this day is high for
this station". This note is the test of that diagnosis.

## What was added

`--features baseline` keeps the five core features and replaces the two
day-of-year terms with:

- the station's trailing 30-day mean, computed from days strictly before the
  target day, falling back to whatever the series has when it is shorter;
- yesterday's mean divided by that baseline, which is scale-free and therefore
  comparable across stations.

The feature count is seven either way, so `seasonal` against `baseline` is a
comparison of content rather than of capacity. `--features core` gives the five
non-seasonal features as a control.

## Results

Static split, 157 training station-days before 2026-10-01, 314 held-out
station-days after it:

```
java -cp out exceedance.Main labels --data data/daily.csv --split 2026-10-01 --features baseline
```

| label | features | AUC | avg precision | Brier | log loss |
| --- | --- | --- | --- | --- | --- |
| absolute: mean > 35 | core (5) | 0.973 | 0.969 | 0.0605 | 0.2176 |
| absolute: mean > 35 | seasonal | 0.842 | 0.846 | 0.3252 | 2.7541 |
| absolute: mean > 35 | **baseline** | **0.976** | **0.974** | **0.0658** | **0.2238** |
| station p90 | core (5) | 0.519 | 0.679 | 0.4482 | 1.4639 |
| station p90 | seasonal | 0.682 | 0.749 | 0.2754 | 0.8764 |
| station p90 | baseline | 0.564 | 0.715 | 0.4377 | 1.3865 |

The core row is the control, and it is the uncomfortable one for the committed
model: five features without any day-of-year term reach AUC 0.973 and Brier 0.0605
on the absolute label, better than the seasonal features' 0.842 and 0.3252. The
seasonal terms are not what makes the static fit work, and on this split they
make it worse. The committed model keeps them because the walk-forward refit was
measured with them and they cost nothing there (see the forward window below);
the honest reading is that the static comparison's gain comes from dropping the
day-of-year terms, not from the station baseline specifically.

Walk-forward refit, December forward window (77 station-days no fit had seen):

| features | AUC | avg precision | Brier | log loss | precision | recall | Brier skill vs rule |
| --- | --- | --- | --- | --- | --- | --- | --- |
| seasonal (7) | **0.976** | **0.986** | **0.0724** | 0.2280 | 0.855 | **0.979** | **+0.303** |
| baseline (7) | 0.963 | 0.978 | 0.0733 | **0.2184** | 0.891 | 0.854 | +0.295 |
| core (5) | 0.963 | 0.978 | 0.0738 | 0.2214 | 0.891 | 0.854 | +0.289 |

## What it says

**The diagnosis was right about the absolute label and wrong about the relative
one.** A frozen model without day-of-year terms is a completely different model:
Brier 0.3252 to 0.0605, AUC 0.842 to 0.973, and the station baseline lands in the
same place (0.0658 and 0.976) rather than clearly ahead of it. The static fit's problem was never that it
lacked information about recent levels; it was that it had no way to know what
"high" means for the station in front of it. A trailing baseline is that way.

The relative label gets worse with the same features (AUC 0.682 to 0.564, Brier
0.2754 to 0.4377). Its problem is not a missing baseline. The likeliest
explanation is that a percentile threshold computed from August and September is
a statement about a season, and the ratio feature makes the model even more
sensitive to the level it is measured against; either way, this experiment does
not rescue it and the label stays a documented dead end.

**Refitting makes the anchor redundant.** On the forward window all three feature
sets are within noise of each other: Brier skill +0.303, +0.295, +0.289. A refit
loop gives the model a current view of the regime every week, which is exactly
what the baseline features hand a frozen model.

So the committed model stays on the seasonal features and the default stays a
refit loop. The practical recommendation is narrow: if someone wants a single
static model rather than a refit, drop the day-of-year terms. `--features core`
and `--features baseline` both land near Brier 0.06 against the seasonal
features' 0.33, and core needs no extra state to compute.

## Caveats

- The static comparison uses one split, and the baseline's 30-day window is a
  choice, not a tuned value. A shorter or longer window would move these numbers.
- The relative-label rows have a prevalence shift between train (0.134) and
  holdout (0.583) that no feature set fixes; that is the seasonal threshold, not
  the model.
- 314 held-out station-days across 6 stations is still small. No intervals are
  quoted.
