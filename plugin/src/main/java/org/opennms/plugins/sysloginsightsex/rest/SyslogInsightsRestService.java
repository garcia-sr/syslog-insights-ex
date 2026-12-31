package org.opennms.plugins.sysloginsightsex.rest;

import java.util.List;

import javax.ws.rs.Consumes;
import javax.ws.rs.DefaultValue;
import javax.ws.rs.FormParam;
import javax.ws.rs.GET;
import javax.ws.rs.POST;
import javax.ws.rs.Path;
import javax.ws.rs.Produces;
import javax.ws.rs.QueryParam;
import javax.ws.rs.core.Context;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;
import javax.ws.rs.core.SecurityContext;

/**
 * Published at {@code /opennms/rest/syslog-insights-ex} through OpenNMS' OSGi REST whiteboard
 * ({@code application-path=/rest}), so the usual OpenNMS login and session apply.
 */
@Path("/syslog-insights-ex")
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
    /**
     * Searches the stored messages of a scope and time range for pasted text: a whole syslog message or any part of
     * one. Exact matches first, then messages containing the text, the same message with other values, and messages
     * containing all or some of its words. Uses the same cached data as {@link #report}.
     *
     * @param q     the text to look for (up to 4000 characters)
     * @param limit the most messages to return (1-500)
     */
    @GET
    @Path("/search")
    @Produces(MediaType.APPLICATION_JSON)
    Response search(@QueryParam("q") String q,
                    @QueryParam("range") @DefaultValue("24h") String range,
                    @QueryParam("from") Long from,
                    @QueryParam("to") Long to,
                    @QueryParam("scope") @DefaultValue("all") String scope,
                    @QueryParam("limit") @DefaultValue("100") int limit,
                    @QueryParam("confirm") @DefaultValue("false") boolean confirm);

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

    // --- definition builder ------------------------------------------------------------------

    /** Whether the user may install rules, and the Syslogd rule files that exist. */
    @GET
    @Path("/definition/info")
    @Produces(MediaType.APPLICATION_JSON)
    Response definitionInfo(@Context SecurityContext security);

    /** The example message split into variable parts, words and literal text, each with a regex. */
    @GET
    @Path("/definition/tokens")
    @Produces(MediaType.APPLICATION_JSON)
    Response tokens(@QueryParam("message") String message);

    /**
     * Runs a regex against the distinct messages of the report for the same scope and time range. A GET, so
     * every user who can open the report can test (OpenNMS lets only ROLE_REST / ROLE_ADMIN POST to /rest).
     *
     * @param sample the row's example message; messages with the same pattern should match
     */
    @GET
    @Path("/definition/test")
    @Produces(MediaType.APPLICATION_JSON)
    Response testRegex(@QueryParam("regex") String regex,
                       @QueryParam("sample") String sample,
                       @QueryParam("range") @DefaultValue("24h") String range,
                       @QueryParam("from") Long from,
                       @QueryParam("to") Long to,
                       @QueryParam("scope") @DefaultValue("generic") String scope,
                       @QueryParam("confirm") @DefaultValue("false") boolean confirm);

    /**
     * Admins only: appends a rule to etc/syslog/{file}.syslog.xml, imports that file from syslogd-configuration.xml,
     * and reloads Syslogd. Existing rules are never changed. If Syslogd already has a rule for the UEI, nothing is
     * written and 409 {@code existing-rules} lists them, unless {@code confirm} is true; an identical rule is always
     * refused ({@code identical-rule}).
     *
     * @param params parameter names for capture groups 1..n, in order
     */
    @POST
    @Path("/definition/syslog")
    @Consumes(MediaType.APPLICATION_FORM_URLENCODED)
    @Produces(MediaType.APPLICATION_JSON)
    Response installSyslogRule(@Context SecurityContext security,
                               @FormParam("file") String file,
                               @FormParam("uei") String uei,
                               @FormParam("regex") String regex,
                               @FormParam("process") String process,
                               @FormParam("param") List<String> params,
                               @FormParam("confirm") @DefaultValue("false") boolean confirm);

    /**
     * Step 5: what a test syslog message for an installed rule would be (any user). Sends nothing.
     */
    @GET
    @Path("/definition/syslog/test")
    @Produces(MediaType.APPLICATION_JSON)
    Response previewSyslogTest(@QueryParam("uei") String uei, @QueryParam("eventId") long eventId);

    /**
     * Step 5 (admins only): sends that one message to this server's own Syslogd and waits up to 10 seconds for the
     * event. The message is a copy of the stored example event, never text from the request.
     */
    @POST
    @Path("/definition/syslog/test")
    @Consumes(MediaType.APPLICATION_FORM_URLENCODED)
    @Produces(MediaType.APPLICATION_JSON)
    Response sendSyslogTest(@Context SecurityContext security,
                            @FormParam("uei") String uei,
                            @FormParam("eventId") long eventId);

    /**
     * Checks one {@code <event>} definition before it is added to the Event Configuration: safe parsing, the running
     * OpenNMS's eventconf.xsd, required elements, the expected UEI, and no command-running elements or active HTML.
     * Changes nothing. Returns {@code {"ok": bool, "problems": [..]}}.
     */
    @POST
    @Path("/definition/event/check")
    @Consumes(MediaType.APPLICATION_FORM_URLENCODED)
    @Produces(MediaType.APPLICATION_JSON)
    Response checkEventXml(@FormParam("xml") String xml, @FormParam("uei") String uei);
}
