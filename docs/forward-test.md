# Forward test on unseen days

Issue #1 asked for the refit cadence to be tested on days the sensitivity sweep
never saw. The sweep's best row, refitting every 3 days, scored a Brier skill
score of +0.137 against the persistence rule on the October-November holdout, but
that number was found by looking at the holdout, so it was a hypothesis. This is
the test.

## Data

The archive had December data, so `tools/fetch_daily.mjs` was extended to pull
2026-12 and the committed `data/daily.csv` grew from 478 to 555 station-days.
The new rows are 77 station-days across 5 stations, 2026-12-01 to 2026-12-18;
station 2960641 has no December files in the archive, so it drops out of the
window. Exceedance prevalence in the window is 0.623.

## Protocol

- Fit on everything before each refit boundary, including the October-November
  days that were previously held out. The forward window is December, which no
  fit has ever seen, so this is a genuine forward test rather than another slice
  of the same holdout.
- Window: `--start 2026-12-01 --end 2026-12-18`, trailing 60 days, half-life 30
  days, refitting every 7 days (the default) and every 3 days (the hypothesis).
- The leakage check prints the earliest training day used: 2026-11-30, one day
  before the first prediction.

```
java -cp out exceedance.Main backtest --data data/daily.csv --model models/model.txt \
  --split 2026-10-01 --start 2026-12-01 --end 2026-12-18 --refit-every 7
```

## Results

77 station-days, prevalence 0.623.

| forecast | AUC | avg precision | Brier | log loss | precision | recall | Brier skill vs rule |
| --- | --- | --- | --- | --- | --- | --- | --- |
| walk-forward, 7-day refit | **0.976** | **0.986** | 0.0724 | 0.2280 | 0.855 | **0.979** | **+0.303** |
| walk-forward, 3-day refit | 0.974 | 0.986 | **0.0682** | **0.2111** | **0.865** | 0.938 | **+0.344** |
| static model | 0.909 | 0.947 | 0.3766 | 6.2261 | 0.623 | 1.000 | -2.625 |
| rule: yesterday > 35 | 0.889 | 0.948 | 0.1039 | 2.8708 | 0.917 | 0.917 | 0.000 |
| climatology | 0.500 | 0.605 | 0.2348 | 0.6624 | 0.623 | 1.000 | -1.260 |

This is the first time the model beats the persistence rule on Brier, and it does
it on days nobody looked at while building it: +0.303 at the default 7-day
cadence and +0.344 at 3 days. The static fit, meanwhile, is worse than the rule
by a wide margin (Brier 0.3766 against 0.1039), which is the failure the
walk-forward refit was built to fix, still visible in the same table.

## Did the hypothesis hold?

Mostly, and the margin is small. The 3-day cadence beats the default on Brier
(0.0682 against 0.0724), log loss (0.2111 against 0.2280), precision (0.865
against 0.855) and Brier skill (+0.344 against +0.303). It loses on AUC (0.974
against 0.976) and recall (0.938 against 0.979).

So the holdout's +0.137 became +0.344 here, in the same direction but a much
larger number, and the two metrics the 3-day cadence loses are the two the 7-day
cadence wins. With 77 station-days and one 18-day window, that is not enough to
move a default: a difference of 0.006 in Brier is well inside what one station's
weather can do. The default stays at 7 days; the evidence for 3 days is now
"supported, not established".

## Do the seasonal terms earn their weights?

Issue #3 asked whether the day-of-year terms still pull their weight once the
model refits. `--drop-seasonal` fits the same model on the five non-seasonal
features:

| features | AUC | avg precision | Brier | log loss | precision | recall | Brier skill vs rule |
| --- | --- | --- | --- | --- | --- | --- | --- |
| seven, with day-of-year | 0.976 | 0.986 | 0.0724 | 0.2280 | 0.855 | 0.979 | +0.303 |
| five, without | 0.963 | 0.978 | 0.0738 | 0.2214 | 0.891 | 0.854 | +0.289 |

They are worth about 0.013 AUC and 0.014 Brier skill on this window: a real but
small contribution, and the model is close to as good without them. They are not
the dominant term they were in the static fit, which is consistent with the
argument that they were acting as a season flag when the training window was one
season.

## Caveats

- 77 station-days across 5 stations and 18 days is small. No confidence intervals
  are quoted, and none of these differences should be read as settled.
- One December window in one season. A forward test that repeats this every month
  would be worth more than any single window.
- The static model's log loss of 6.23 comes from confident wrong answers; it is a
  real number from a real fit, not a bug, and it is the reason the refit exists.
