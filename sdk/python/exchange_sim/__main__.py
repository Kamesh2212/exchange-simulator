"""Command line:

    python -m exchange_sim backtest examples/sma_crossover.py --ticks 14400 --seed 42
    python -m exchange_sim backtest examples/sma_crossover.py --upload --user alice   # save to the web app
    python -m exchange_sim live examples/sma_crossover.py --user alice --duration 300

The file must define exactly one Strategy subclass (or name one with --strategy).
For live mode and --upload the password is read from $EXCHANGE_PASSWORD or prompted for.
"""
from __future__ import annotations

import argparse
import getpass
import importlib.util
import inspect
import os
import sys

from .backtest import DEFAULT_URL as BACKTEST_URL, WEB_URL, run_backtest
from .live import DEFAULT_URL as LIVE_URL, run_live
from .strategy import Strategy


def load_strategy(path: str, name: str | None) -> Strategy:
    spec = importlib.util.spec_from_file_location("user_strategy", path)
    if spec is None or spec.loader is None:
        sys.exit(f"cannot load {path}")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    classes = [c for _, c in inspect.getmembers(module, inspect.isclass)
               if issubclass(c, Strategy) and c is not Strategy and c.__module__ == module.__name__]
    if name:
        classes = [c for c in classes if c.__name__ == name]
    if len(classes) != 1:
        found = ", ".join(c.__name__ for c in classes) or "none"
        sys.exit(f"{path}: expected one Strategy subclass, found {found} (use --strategy NAME)")
    return classes[0]()


def main(argv=None) -> None:
    p = argparse.ArgumentParser(prog="python -m exchange_sim", description=__doc__,
                                formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = p.add_subparsers(dest="mode", required=True)

    b = sub.add_parser("backtest", help="test a strategy on a private, repeatable market")
    b.add_argument("file")
    b.add_argument("--strategy")
    b.add_argument("--ticks", type=int, default=14_400, help="1 tick = 0.25s; 14400 = one simulated hour")
    b.add_argument("--seed", type=int)
    b.add_argument("--cash", type=float, default=100_000)
    b.add_argument("--no-fees", action="store_true", help="run without exchange fees, for comparison")
    b.add_argument("--url", default=BACKTEST_URL)
    b.add_argument("--upload", action="store_true", help="save the result to your account (web app Backtests page)")
    b.add_argument("--user", help="web app username, for --upload")
    b.add_argument("--web-url", default=WEB_URL)

    l = sub.add_parser("live", help="trade a strategy on the live simulated market")
    l.add_argument("file")
    l.add_argument("--strategy")
    l.add_argument("--user", required=True)
    l.add_argument("--duration", type=float, default=300, help="seconds")
    l.add_argument("--interval", type=float, default=1.0, help="seconds between on_tick calls")
    l.add_argument("--url", default=LIVE_URL)

    args = p.parse_args(argv)
    strategy = load_strategy(args.file, args.strategy)
    if args.mode == "backtest":
        if args.upload and not args.user:
            sys.exit("--upload needs --user")
        result = run_backtest(strategy, ticks=args.ticks, seed=args.seed, starting_cash=args.cash, url=args.url,
                              fees=not args.no_fees)
        for line in result.logs[-10:]:
            print("  " + line)
        if args.upload:
            password = os.environ.get("EXCHANGE_PASSWORD") or getpass.getpass(f"Password for {args.user}: ")
            saved = result.upload(args.user, password, url=args.web_url)
            print(f"Saved to your Backtests page as \"{saved['name']}\" ({args.web_url}/backtests)")
    else:
        password = os.environ.get("EXCHANGE_PASSWORD") or getpass.getpass(f"Password for {args.user}: ")
        run_live(strategy, args.user, password, duration=args.duration, interval=args.interval, url=args.url)


if __name__ == "__main__":
    main()
