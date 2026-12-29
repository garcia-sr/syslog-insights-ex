package org.opennms.plugins.sysloginsights.rest;

import javax.ws.rs.DefaultValue;
import javax.ws.rs.GET;
import javax.ws.rs.Path;
import javax.ws.rs.Produces;
import javax.ws.rs.QueryParam;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;

/**
 * Published at {@code /opennms/rest/syslog-insights} through OpenNMS' OSGi REST whiteboard
 * ({@code application-path=/rest}), so the usual OpenNMS login and session apply.
 */
@Path("/syslog-insights")
public interface SyslogInsightsRestService {

    /** Plugin version, settings, and cheap table statistics for the "everything" warning. */
    @GET
    @Path("/info")
    @Produces(MediaType.APPLICATION_JSON)
    Response info();

    /**
     * @param range    1h, 24h, 7d, 30d, custom or all
     * @param from     custom range start, epoch milliseconds
     * @param to       custom range end, epoch milliseconds
     * @param grouping pattern (similar messages together) or exact
     * @param scope    generic (uei.opennms.org/syslogd/...) or all (every event from syslogd)
     * @param limit    number of message groups to return (1-1000)
     * @param confirm  must be true for range=all
     * @param refresh  true to bypass the result cache
     */
    @GET
    @Path("/report")
    @Produces(MediaType.APPLICATION_JSON)
    Response report(@QueryParam("range") @DefaultValue("24h") String range,
                    @QueryParam("from") Long from,
                    @QueryParam("to") Long to,
                    @QueryParam("grouping") @DefaultValue("pattern") String grouping,
                    @QueryParam("scope") @DefaultValue("generic") String scope,
                    @QueryParam("limit") @DefaultValue("25") int limit,
                    @QueryParam("confirm") @DefaultValue("false") boolean confirm,
                    @QueryParam("refresh") @DefaultValue("false") boolean refresh);

    /**
     * Same parameters as {@link #report}, plus the file format (csv or xlsx) and the time zone dates are
     * written in (an IANA name such as Europe/Madrid; defaults to the server's zone).
     */
    @GET
    @Path("/export")
    Response export(@QueryParam("format") @DefaultValue("xlsx") String format,
                    @QueryParam("tz") String timeZone,
                    @QueryParam("range") @DefaultValue("24h") String range,
                    @QueryParam("from") Long from,
                    @QueryParam("to") Long to,
                    @QueryParam("grouping") @DefaultValue("pattern") String grouping,
                    @QueryParam("scope") @DefaultValue("generic") String scope,
                    @QueryParam("limit") @DefaultValue("25") int limit,
                    @QueryParam("confirm") @DefaultValue("false") boolean confirm);
}
