package tradeexchange.simulator.api;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tradeexchange.simulator.engine.SimulationEngine;

import java.util.List;
import java.util.Map;

/** Observe and steer the simulated market. */
@RestController
@RequestMapping("/api/simulator")
public class SimulatorController {

    private final SimulationEngine engine;

    public SimulatorController(SimulationEngine engine) {
        this.engine = engine;
    }

    /** Fair value vs traded price per instrument, order counts, recent news. */
    @GetMapping("/status")
    public SimulationEngine.Status status() {
        return engine.status();
    }

    /** Every simulated participant with its P&L, best first. */
    @GetMapping("/agents")
    public List<SimulationEngine.AgentStatus> agents() {
        return engine.agentStatus();
    }

    @PostMapping("/start")
    public Map<String, Object> start() {
        engine.start();
        return Map.of("running", true);
    }

    /** Stops the agents and cancels all their resting orders. */
    @PostMapping("/stop")
    public Map<String, Object> stop() {
        engine.stop();
        return Map.of("running", false);
    }

    public record NewsRequest(@NotBlank String symbol,
                              @DecimalMin("-50") @DecimalMax("50") double movePct) {}

    /** Inject news: moves the hidden fair value, e.g. {"symbol":"AAPL","movePct":5}. */
    @PostMapping("/news")
    public ResponseEntity<?> news(@Valid @RequestBody NewsRequest request) {
        try {
            engine.triggerNews(request.symbol().toUpperCase(), request.movePct());
            return ResponseEntity.ok(Map.of("symbol", request.symbol().toUpperCase(), "movePct", request.movePct()));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        }
    }
}
