package org.brlog.workaudit.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import org.brlog.workaudit.model.EntityRef;
import org.brlog.workaudit.parse.TooltipParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class TooltipParserTest {
    @Test
    void realSampleFromFlowEditor() {
        EntityRef r = TooltipParser.parse("dev-is.example.test:6555@MyPackage/my.ns.pub:getThing").orElseThrow();
        assertEquals("dev-is.example.test:6555", r.server());
        assertEquals("MyPackage", r.pkg());
        assertEquals("my.ns.pub:getThing", r.entity());
    }

    @Test
    void nestedNamespaceIsKeptWhole() {
        EntityRef r = TooltipParser.parse("h:5555@Pkg/a.b.c.d.e:svc").orElseThrow();
        assertEquals("a.b.c.d.e:svc", r.entity());
    }

    @Test
    void hostIsLowerCasedAndPortKept() {
        EntityRef r = TooltipParser.parse("DEV-IS.Example.TEST:5555@Pkg/x:y").orElseThrow();
        assertEquals("dev-is.example.test:5555", r.server());
    }

    @Test
    void spacesInPackageAndEntityAreAccepted() {
        EntityRef r = TooltipParser.parse("h:5555@My Package/my ns:my service").orElseThrow();
        assertEquals("My Package", r.pkg());
        assertEquals("my ns:my service", r.entity());
    }

    @Test
    void surroundingBlanksAreIgnored() {
        assertTrue(TooltipParser.parse("   h:5555@Pkg/ns:name  ").isPresent());
        assertEquals("ns:name", TooltipParser.parse("h:5555@Pkg/ns:name  ").orElseThrow().entity());
    }

    @Test
    void slashesInTheEntityAreKept() {
        assertEquals("a/b:c", TooltipParser.parse("h:1@Pkg/a/b:c").orElseThrow().entity());
    }

    @Test
    void onlyTheFirstLineIsParsed() {
        EntityRef r = TooltipParser.parse("h:5555@Pkg/ns:name\nextra line\r\nmore").orElseThrow();
        assertEquals("ns:name", r.entity());
    }

    @Test
    void ipv4AndIpv6Hosts() {
        assertEquals("10.0.0.5:5555", TooltipParser.parse("10.0.0.5:5555@P/e:n").orElseThrow().server());
        assertEquals("[::1]:5555", TooltipParser.parse("[::1]:5555@P/e:n").orElseThrow().server());
    }

    @ParameterizedTest
    @ValueSource(strings = { "", " ", "no tooltip at all", "h:5555", "h:5555@", "h:5555@Pkg", "h:5555@Pkg/",
            "h:5555@Pkg/   ", "h:5555@/ns:name", "h:@Pkg/ns:name", "h:0@Pkg/ns:name", "h:65536@Pkg/ns:name",
            "h:123456@Pkg/ns:name", "h:abc@Pkg/ns:name", ":5555@Pkg/ns:name", "h 1:5555@Pkg/ns:name",
            "-h:5555@Pkg/ns:name", "h:5555Pkg/ns:name", "[zz]:5555@Pkg/ns:name", "[::1:5555@Pkg/ns:name" })
    void malformedInputIsRejected(String s) {
        assertEquals(Optional.empty(), TooltipParser.parse(s));
    }

    @Test
    void nullIsRejected() {
        assertFalse(TooltipParser.parse(null).isPresent());
    }

    @Test
    void controlCharactersAreRejected() {
        assertFalse(TooltipParser.parse("h:5555@Pkg/ns:na\u0007me").isPresent());
        assertFalse(TooltipParser.parse("h:5555@Pkg/ns:na\tme").isPresent());
        assertFalse(TooltipParser.parse("h:5555@Pkg/ns:na\u0085me").isPresent());
    }

    @Test
    void overlongFirstLineIsRejectedButLongSecondLineIsNot() {
        String longName = "x".repeat(TooltipParser.MAX_LENGTH);
        assertFalse(TooltipParser.parse("h:5555@Pkg/" + longName).isPresent());
        assertTrue(TooltipParser.parse("h:5555@Pkg/ns:n\n" + longName).isPresent());
    }

    @Test
    void entityAndPackageLimitsAreEnforced() {
        assertFalse(TooltipParser.parse("h:5@" + "p".repeat(EntityRef.MAX_PACKAGE + 1) + "/e").isPresent());
        assertFalse(TooltipParser.parse("h:5@p/" + "e".repeat(EntityRef.MAX_ENTITY + 1)).isPresent());
        assertTrue(TooltipParser.parse("h:5@p/" + "e".repeat(EntityRef.MAX_ENTITY)).isPresent());
    }

    @Test
    void hostLabelRules() {
        assertFalse(TooltipParser.parse("a..b:5@P/e").isPresent());
        assertFalse(TooltipParser.parse("a-.b:5@P/e").isPresent());
        assertTrue(TooltipParser.parse("a-b.c_d:5@P/e").isPresent());
    }
}
