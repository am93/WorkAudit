package org.brlog.workaudit.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;

import org.brlog.workaudit.Activator;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.osgi.framework.Bundle;
import org.osgi.framework.FrameworkUtil;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/** plugin.xml typos are not caught by the compiler: classes must load, icons must exist, ids must be consistent. */
class PluginDescriptorTest {
    private static Bundle bundle;
    private static Document doc;

    @BeforeAll
    static void load() throws Exception {
        bundle = FrameworkUtil.getBundle(Activator.class);
        assertNotNull(bundle, "tests must run inside the OSGi runtime");
        URL u = bundle.getEntry("plugin.xml");
        assertNotNull(u, "plugin.xml missing from the bundle");
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        try (InputStream in = u.openStream()) {
            doc = f.newDocumentBuilder().parse(in);
        }
    }

    private static List<Element> all() {
        List<Element> l = new ArrayList<>();
        NodeList nl = doc.getElementsByTagName("*");
        for (int i = 0; i < nl.getLength(); i++) {
            l.add((Element) nl.item(i));
        }
        return l;
    }

    private static List<Element> byTag(String tag) {
        List<Element> l = new ArrayList<>();
        NodeList nl = doc.getElementsByTagName(tag);
        for (int i = 0; i < nl.getLength(); i++) {
            l.add((Element) nl.item(i));
        }
        return l;
    }

    @Test
    void everyClassAttributeLoadsWithoutInitialisation() throws Exception {
        int n = 0;
        for (Element e : all()) {
            String cls = e.getAttribute("class");
            if (!cls.isEmpty()) {
                n++;
                Class<?> c = Class.forName(cls, false, Activator.class.getClassLoader());
                assertNotNull(c, cls);
                assertTrue(c.getName().startsWith("org.brlog.workaudit."), cls);
            }
        }
        assertTrue(n >= 4, "expected startup, view, handler and preference page classes, found " + n);
    }

    @Test
    void everyIconAttributeExistsInTheBundle() {
        int n = 0;
        for (Element e : all()) {
            String icon = e.getAttribute("icon");
            if (!icon.isEmpty()) {
                n++;
                assertNotNull(bundle.getEntry(icon), "icon missing: " + icon);
            }
        }
        assertTrue(n >= 1, "the view must have an icon");
    }

    @Test
    void viewIsRegisteredWithItsCategoryAndIconAndIdMatchesTheClassConstant() throws Exception {
        List<Element> views = byTag("view");
        assertEquals(1, views.size());
        Element v = views.get(0);
        assertEquals(org.brlog.workaudit.ui.WorkAuditView.ID, v.getAttribute("id"));
        assertEquals("icons/workaudit.png", v.getAttribute("icon"));
        List<Element> cats = byTag("category");
        assertEquals(1, cats.size());
        assertEquals(cats.get(0).getAttribute("id"), v.getAttribute("category"));
        assertEquals("true", v.getAttribute("restorable"));
    }

    @Test
    void preferencePageAndStartupAreRegistered() {
        List<Element> pages = byTag("page");
        assertEquals(1, pages.size());
        assertEquals("org.brlog.workaudit.ui.preferences", pages.get(0).getAttribute("id"));
        assertEquals(1, byTag("startup").size());
    }

    @Test
    void handlerCommandIsDefined() {
        List<Element> commands = byTag("command");
        List<Element> handlers = byTag("handler");
        assertEquals(1, commands.size());
        assertEquals(1, handlers.size());
        assertEquals(commands.get(0).getAttribute("id"), handlers.get(0).getAttribute("commandId"));
    }

    @Test
    void noUnexpectedExtensionPoints() {
        for (Element e : byTag("extension")) {
            String p = e.getAttribute("point");
            assertTrue(List.of("org.eclipse.ui.startup", "org.eclipse.ui.views", "org.eclipse.ui.commands",
                    "org.eclipse.ui.handlers", "org.eclipse.ui.preferencePages").contains(p), p);
        }
        assertFalse(byTag("extension").isEmpty());
    }
}
