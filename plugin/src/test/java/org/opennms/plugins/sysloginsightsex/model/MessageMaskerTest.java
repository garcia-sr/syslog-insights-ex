package org.opennms.plugins.sysloginsightsex.model;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class MessageMaskerTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            %LINK-3-UPDOWN: Interface GigabitEthernet1/0/24, changed state to down  | %LINK-3-UPDOWN: Interface <IF>, changed state to down
            %LINK-3-UPDOWN: Interface Gi0/1, changed state to up                     | %LINK-3-UPDOWN: Interface <IF>, changed state to up
            Interface ge-0/0/12.0 is down                                            | Interface <IF> is down
            SNMP_TRAP_LINK_DOWN: ifIndex 512, ifAdminStatus up(1), ifName xe-1/2/3   | SNMP_TRAP_LINK_DOWN: ifIndex <NUM>, ifAdminStatus up(<NUM>), ifName <IF>
            Failed password for root from 10.20.30.40 port 52214 ssh2                | Failed password for root from <IP> port <NUM> ssh2
            Login failed from 192.168.1.10:51515                                     | Login failed from <IP>
            Neighbor 2001:db8::1 Down BGP Notification sent                          | Neighbor <IP> Down BGP Notification sent
            Host 00:1a:2b:3c:4d:5e moved from port Te1/1/1 to Te1/1/2                | Host <MAC> moved from port <IF> to <IF>
            Host 001a.2b3c.4d5e flapping                                             | Host <MAC> flapping
            *Mar  1 00:01:02.123: %SYS-5-CONFIG_I: Configured from console           | <TIME>: %SYS-5-CONFIG_I: Configured from console
            2026-12-29T10:15:30.123Z sshd[1234]: session opened                      | <TIME> sshd[<NUM>]: session opened
            link eth0 down after 12:30:45                                            | link <IF> down after <TIME>
            Temperature 71.5 C exceeds threshold on core-sw-12                       | Temperature <NUM> C exceeds threshold on core-sw-12
            Error code 0x8000ffff session 3f2a9c81e4b7d2a6                           | Error code <HEX> session <HEX>
            """)
    void masksVariableParts(String raw, String expected) {
        assertEquals(expected, MessageMasker.mask(raw));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            Interface Gi0/1 changed state to down   | Interface Gi0/2 changed state to down
            Failed login from 10.0.0.1              | Failed login from 172.16.5.99
            Port-channel10 is down                  | Port-channel20 is down
            """)
    void similarMessagesShareAPattern(String a, String b) {
        assertEquals(MessageMasker.mask(a), MessageMasker.mask(b));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            Configuration saved                     | Configuration saved
            '   extra    spaces   '                 | extra spaces
            """)
    void leavesPlainTextAlone(String raw, String expected) {
        assertEquals(expected, MessageMasker.mask(raw));
    }
}
