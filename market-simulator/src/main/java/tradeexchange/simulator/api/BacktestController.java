package tradeexchange.simulator.api;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tradeexchange.simulator.backtest.BacktestMetrics;
import tradeexchange.simulator.backtest.BacktestService;
import tradeexchange.simulator.backtest.BacktestSession;

import java.util.List;
import java.util.Map;

/**
 * Drive a backtest step by step:
 * <pre>
 *   POST   /api/backtests                {ticks, warmupTicks, seed, startingCash} -> first observation
 *   POST   /api/backtests/{id}/step      {actions: [...], advance: n}             -> observation
 *   GET    /api/backtests/{id}/result                                            -> metrics + equity curve
 *   DELETE /api/backtests/{id}
 * </pre>
 */
@RestController
@RequestMapping("/api/backtests")
public class BacktestController {

    private final BacktestService service;

    public BacktestController(BacktestService service) {
        this.service = service;
    }

    public record StepRequest(List<BacktestSession.Action> actions, Integer advance) {}

    public record Created(String id, long seed, int ticks, BacktestSession.Observation observation) {}

    @PostMapping
    public ResponseEntity<Created> create(@RequestBody(required = false) BacktestService.CreateRequest req) {
        BacktestSession s = service.create(req == null ? new BacktestService.CreateRequest(null, null, null, null, null) : req);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(new Created(s.id(), s.seed(), s.totalTicks(), s.peek()));
    }

    @PostMapping("/{id}/step")
    public BacktestSession.Observation step(@PathVariable String id, @RequestBody(required = false) StepRequest req) {
        int advance = req == null || req.advance() == null ? 1 : req.advance();
        if (advance < 0 || advance > 100_000) throw new IllegalArgumentException("advance must be 0..100000");
        return service.get(id).step(req == null ? List.of() : req.actions(), Math.max(advance, 1));
    }

    @GetMapping("/{id}/result")
    public BacktestMetrics result(@PathVariable String id) {
        return service.get(id).metrics();
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable String id) {
        service.delete(id);
        return ResponseEntity.noContent().build();
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> badRequest(IllegalArgumentException e) {
        return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
    }

    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<Map<String, String>> conflict(IllegalStateException e) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(Map.of("message", e.getMessage()));
    }

    @ExceptionHandler(BacktestService.NoSuchElementException.class)
    public ResponseEntity<Map<String, String>> notFound(BacktestService.NoSuchElementException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("message", e.getMessage()));
    }
}
