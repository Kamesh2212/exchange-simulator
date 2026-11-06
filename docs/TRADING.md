# Trading guide

How the simulated market behaves from a trader's point of view: order types, what an order
costs, the market's rules, trading phases and how your money is handled. Everything here applies
the same way to the web app, the REST API, the Python SDK and backtests — the rules live in the
matching engine itself. For how it is built, see [ARCHITECTURE.md](../ARCHITECTURE.md).

- [The market you trade in](#the-market-you-trade-in)
- [Order types](#order-types)
- [Fees](#fees)
- [Order rules](#order-rules)
- [Trading phases: auctions and halts](#trading-phases-auctions-and-halts)
- [Your account: reservations and settlement](#your-account-reservations-and-settlement)
- [Order statuses](#order-statuses)
- [Backtests](#backtests)
- [Settings](#settings)

## The market you trade in

Three stocks trade by default: **AAPL, MSFT and TSLA**. Besides you and any other players, 21
simulated traders are in the market all the time:

| Trader | How many | What they do |
|---|---|---|
| Market makers | 3 | always show a bid and an ask (two layers deep), so there's someone to trade with |
| Noise traders | 10 | small random orders — everyday volume |
| Momentum traders | 3 | follow trends |
| Mean-reversion traders | 3 | bet against big moves |
| Informed traders | 2 | know each stock's hidden **fair value** and trade towards it |

The fair value moves randomly and occasionally jumps on **news** (you can fire news yourself on
the Market page). Only the informed traders see it; everyone else sees only prices, so a news
move reaches the price through trading — typically within a minute or two.

Prices are always real trades: the price shown is the last trade, and every candle on the chart
is built from trades.

## Order types

| Type | What it does |
|---|---|
| **MARKET** | Trades now at the best prices available (up to 5% from the last trade — see *MARKET protection*). Whatever can't trade is cancelled. |
| **LIMIT** | Trades only at your price or better. With **time in force**: |
| &nbsp;&nbsp;GTC (default) | whatever doesn't trade now waits in the order book until it trades or you cancel it |
| &nbsp;&nbsp;IOC | *immediate or cancel*: trades what it can right now, cancels the rest |
| &nbsp;&nbsp;FOK | *fill or kill*: trades the whole quantity right now, or nothing at all |
| **STOP** | Waits, hidden, until a trade reaches your **stop price** — a BUY stop at or above it, a SELL stop at or below it — then becomes a MARKET order. A SELL stop below the price is a **stop-loss**; a BUY stop above it catches a breakout. |
| **STOP_LIMIT** | The same trigger, then becomes a LIMIT order at your **limit price**. |

More about stops:
- They never show in the order book, so nobody can see or trade against them before they fire.
- If the last trade is already past your stop when you place it, it fires immediately (the order
  ticket warns you).
- Several stops reached by the same trade fire oldest first, and one stop's trades can set off the
  next.
- They wait through auctions and halts; the reopening price can set them off.
- A stop-limit's limit price is checked against the price band when it fires, not when placed.

## Fees

Every fill pays a fee, as a share of the fill's value:

| | Rate | When |
|---|---|---|
| **Maker** | 0.02% | your order was resting in the book and someone traded against it |
| **Taker** | 0.10% | your order traded immediately against a resting one |

Trades in an auction charge both sides the maker rate. Fees are paid from cash and counted in
your **realized P&L**; each order and the portfolio show the fees paid. The order ticket shows the
expected fee before you send an order.

## Order rules

Orders that break a rule are rejected, and the reason is shown on the order.

| Rule | Default | Meaning |
|---|---|---|
| Tick size | 0.01 | prices in whole pennies — 189.355 is rejected |
| Lot size | 1 share | whole shares only |
| Price band | ±10% of the last trade | a limit price further away is rejected as a likely typo (no band before a stock's first trade) |
| MARKET protection | 5% | a MARKET order (or a fired STOP) never trades more than 5% beyond the last trade; the rest is cancelled |
| Short selling | not allowed | you can only sell shares you hold |

## Trading phases: auctions and halts

Each stock is always in one of three phases. The Trade page shows a banner during an auction or
halt, with a countdown and the **indicative price** — what the auction would trade at right now.

| Phase | What happens |
|---|---|
| **Opening auction** | The first 30 seconds after a stock starts trading. LIMIT orders are collected **without trading**, even if they cross. When the auction ends, everything that can trade does, **at one price**. MARKET, IOC and FOK orders are refused until then. |
| **Continuous** | Normal trading: every order is matched as it arrives. |
| **Halted** | A **circuit breaker**: if trades within 60 seconds span 5% or more, the stock halts for 2 minutes. Orders are collected as in an auction, and trading reopens with one. The reason is shown, e.g. "price moved 5.1% within 60 s, 195 to 205". |

**The auction price** is the one at which the most shares trade. If several prices tie, the
winner is the one leaving the smallest gap between buyers and sellers, then the one closest to the
last trade, then the lower one. Buyers are filled best price first, then in order of arrival; the
same for sellers.

## Your account: reservations and settlement

Every account starts with **£100,000** of play money.

- **Placing an order reserves what it could spend.** A BUY reserves cash: limit price × quantity
  (for a MARKET or STOP buy: the current price + 10%), plus the worst-case 0.10% fee. A SELL
  reserves the shares. Reserved money can't be used by another order, so you can never spend the
  same cash twice. The portfolio shows **cash**, **reserved** and **available**.
- **Each fill settles at once:** cash, shares, average cost, realized P&L and fee.
- **When an order finishes** (filled, cancelled or rejected) whatever it still had reserved comes
  back — for example the unused cash when a limit buy fills at a better price.
- **P&L:** *realized* is locked in by selling (after fees); *unrealized* is what your shares
  would make or lose at the current price.
- If the connection to the exchange resets, your working orders are cancelled (the order says
  why) and their reservations come back.

## Order statuses

| Status | Shown as | Meaning |
|---|---|---|
| `EXECUTING` | Working | accepted, waiting in the book (or, for a stop, waiting for its trigger) |
| `PARTIALLY_FILLED` | Part filled | some of it has traded; the rest is still working |
| `PENDING_CANCEL` | Cancelling | you asked to cancel; waiting for the exchange to confirm |
| `FILLED` | Filled | all of it traded |
| `CANCELLED` | Cancelled | cancelled by you, or the unfilled rest of an IOC / MARKET order |
| `FAILED` | Rejected | refused — the reason is on the order |

## Backtests

A backtest runs your strategy on a **private copy of the market**: the same matching engine,
rules, fees, auctions and the same 21 traders — but nobody else, and time moves as fast as your
strategy can decide. The **seed** decides how the market behaves: the same seed gives the same
market, so you can change one thing about a strategy and compare fairly.

You can run backtests from the **Backtests** page (built-in strategies with your own parameters)
or from Python ([sdk/python/README.md](../sdk/python/README.md)). Each result shows:

| Metric | Meaning |
|---|---|
| Return | how much the account grew or shrank |
| vs buy & hold | your return minus simply buying at the start and holding |
| Max drawdown | the largest fall from a peak |
| Sharpe | return per unit of risk, annualised — compare runs of the same length |
| Win rate | share of selling fills that made money after fees |
| Fees | total fees paid |

Runs saved before fees existed are labelled **before fees** — they aren't directly comparable.
A backtest can also run without fees for comparison (SDK `fees=False`, CLI `--no-fees`).

## Settings

The defaults above live in `ConfigService/src/main/resources/config-repo/exchange-service.yml`
(and `order-service.yml` for the taker rate used in reservations) as `${SETTING:default}`. Change
the default there, or set the environment variable on the service. With `docker compose`,
`OPENING_AUCTION_SECONDS`, `HALT_SECONDS`, `BREAKER_MOVE` and `STARTING_CASH` are already passed
through from your `.env`; the others need adding to the service's `environment:` in
`docker-compose.yml` first.

| Setting | Default | |
|---|---|---|
| `MAKER_FEE_RATE` / `TAKER_FEE_RATE` | 0.0002 / 0.0010 | fee rates |
| `TICK_SIZE`, `LOT_SIZE` | 0.01, 1 | `0` switches the rule off |
| `PRICE_BAND`, `MARKET_PROTECTION` | 0.10, 0.05 | `0` switches the rule off |
| `OPENING_AUCTION_SECONDS` | 30 | `0` = no opening auction |
| `BREAKER_MOVE`, `BREAKER_WINDOW_SECONDS`, `HALT_SECONDS` | 0.05, 60, 120 | `BREAKER_MOVE=0` = no circuit breaker |
| `STARTING_CASH` | 100000 | play money for new web accounts |

Backtests always use the defaults.
