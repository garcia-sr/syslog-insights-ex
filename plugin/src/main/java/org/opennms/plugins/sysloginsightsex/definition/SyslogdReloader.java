package org.opennms.plugins.sysloginsightsex.definition;

import java.net.InetAddress;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

import org.opennms.integration.api.v1.events.EventForwarder;
import org.opennms.integration.api.v1.model.EventParameter;
import org.opennms.integration.api.v1.model.InMemoryEvent;
import org.opennms.integration.api.v1.model.Severity;
import org.opennms.plugins.sysloginsightsex.db.SyslogEventRepository;

/**
 * Asks Syslogd to re-read its configuration with the standard {@code reloadDaemonConfig} event (the same
 * one {@code send-event.pl} or the Karaf shell would send), then waits for the success or failure event
 * Syslogd answers with.
 */
public class SyslogdReloader {
    public static final String RELOAD_UEI = "uei.opennms.org/internal/reloadDaemonConfig";
    public static final String SUCCESS_UEI = "uei.opennms.org/internal/reloadDaemonConfigSuccessful";
    public static final String FAILED_UEI = "uei.opennms.org/internal/reloadDaemonConfigFailed";

    /** ok: Syslogd confirmed; failed: Syslogd reported an error (message has the reason); unknown: no answer yet. */
    public record Result(String status, String message) {
    }

    private final EventForwarder forwarder;
    private final SyslogEventRepository repository;

    public SyslogdReloader(EventForwarder forwarder, SyslogEventRepository repository) {
        this.forwarder = Objects.requireNonNull(forwarder);
        this.repository = Objects.requireNonNull(repository);
    }

    public Result reload(Duration wait) {
        // Event times come from the same JVM clock; the margin covers rounding in the database.
        final Instant since = Instant.now().minusSeconds(2);
        try {
            forwarder.sendSync(new ReloadEvent());
        } catch (Exception e) {
            return new Result("failed", "Could not send the reload event: " + e.getMessage());
        }
        final long deadline = System.nanoTime() + wait.toNanos();
        while (System.nanoTime() < deadline) {
            try {
                Thread.sleep(500);
                final Optional<SyslogEventRepository.ReloadAnswer> answer = repository.reloadAnswer("syslogd", since);
                if (answer.isPresent()) {
                    return SUCCESS_UEI.equals(answer.get().uei())
                            ? new Result("ok", "Syslogd reloaded its configuration.")
                            : new Result("failed", "Syslogd could not reload: " + Objects.requireNonNullElse(answer.get().reason(), "no reason given") + ". Check karaf.log and syslogd.log.");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception e) {
                return new Result("unknown", "The reload was requested, but its result could not be read: " + e.getMessage());
            }
        }
        return new Result("unknown", "The reload was requested, but Syslogd has not answered yet. Check the Events page for reloadDaemonConfigSuccessful.");
    }

    private static final class ReloadEvent implements InMemoryEvent {
        private final List<EventParameter> params = List.of(new Param("daemonName", "Syslogd"));

        @Override public String getUei() { return RELOAD_UEI; }
        @Override public String getSource() { return "syslog-insights-ex"; }
        @Override public InetAddress getInterface() { return null; }
        @Override public String getService() { return null; }
        @Override public Date getTime() { return new Date(); }
        @Override public Severity getSeverity() { return Severity.NORMAL; }
        @Override public Integer getNodeId() { return null; }
        @Override public List<EventParameter> getParameters() { return params; }

        @Override
        public Optional<String> getParameterValue(String name) {
            return params.stream().filter(p -> p.getName().equals(name)).map(EventParameter::getValue).findFirst();
        }

        @Override
        public List<EventParameter> getParametersByName(String name) {
            return params.stream().filter(p -> p.getName().equals(name)).collect(Collectors.toList());
        }
    }

    private record Param(String name, String value) implements EventParameter {
        @Override public String getName() { return name; }
        @Override public String getValue() { return value; }
    }
}
