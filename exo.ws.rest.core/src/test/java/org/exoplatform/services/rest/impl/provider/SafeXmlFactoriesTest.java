/*
 * This file is part of the Meeds project (https://meeds.io/).
 * Copyright (C) 2026 Meeds Association
 * contact@meeds.io
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Lesser General Public
 * License as published by the Free Software Foundation; either
 * version 3 of the License, or (at your option) any later version.
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
 * Lesser General Public License for more details.
 * You should have received a copy of the GNU Lesser General Public License
 * along with this program; if not, write to the Free Software Foundation,
 * Inc., 51 Franklin Street, Fifth Floor, Boston, MA  02110-1301, USA.
 */
package org.exoplatform.services.rest.impl.provider;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicInteger;

import javax.ws.rs.WebApplicationException;
import javax.ws.rs.core.MediaType;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.stream.XMLEventReader;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.events.XMLEvent;
import javax.xml.transform.dom.DOMSource;

import org.w3c.dom.Document;
import org.xml.sax.SAXParseException;

import junit.framework.TestCase;

/**
 * A request body that refers to an external DTD or entity is refused, on the
 * JDK's StAX provider named explicitly (Woodstox is not on this module's test
 * classpath) and on the DOM parser; a body without DOCTYPE still parses.
 */
public class SafeXmlFactoriesTest extends TestCase
{

   private static final String FILE_CONTENT = "file-content";

   private File file;

   private ServerSocket server;

   private final AtomicInteger connections = new AtomicInteger();

   @Override
   protected void setUp() throws Exception
   {
      super.setUp();
      file = File.createTempFile("entity", ".txt");
      Files.writeString(file.toPath(), FILE_CONTENT);
      server = new ServerSocket(0);
      server.setSoTimeout(200);
      Thread listener = new Thread(() -> {
         while (!server.isClosed())
         {
            try (Socket socket = server.accept())
            {
               connections.incrementAndGet();
            }
            catch (SocketTimeoutException e)
            {
               // keep listening until the test closes the socket
            }
            catch (IOException e)
            {
               return;
            }
         }
      });
      listener.setDaemon(true);
      listener.start();
   }

   @Override
   protected void tearDown() throws Exception
   {
      server.close();
      Files.deleteIfExists(file.toPath());
      super.tearDown();
   }

   public void testStaxRefusesAnExternalGeneralEntity() throws Exception
   {
      String xml = "<?xml version=\"1.0\"?><!DOCTYPE r [<!ENTITY e SYSTEM \"" + file.toURI() + "\">]><r>&e;</r>";
      assertStaxRefuses(xml);
   }

   public void testStaxRefusesAnExternalParameterEntityAndCallsNoHost() throws Exception
   {
      String xml = "<?xml version=\"1.0\"?><!DOCTYPE r [<!ENTITY % p SYSTEM \"" + localUrl() + "\">%p;]><r/>";
      assertStaxRefuses(xml);
      assertNoConnection();
   }

   public void testStaxRefusesAnExternalDtdSubset() throws Exception
   {
      String xml = "<?xml version=\"1.0\"?><!DOCTYPE r SYSTEM \"" + localUrl() + "\"><r/>";
      assertStaxRefuses(xml);
      assertNoConnection();
   }

   /**
    * The resolver alone refuses: Woodstox does not support
    * {@link javax.xml.XMLConstants#ACCESS_EXTERNAL_DTD}, so the resolver is its
    * only guard. External access is reopened here to take that property out.
    */
   public void testStaxResolverAloneRefusesAnExternalEntity() throws Exception
   {
      XMLInputFactory factory = jdkFactory();
      factory.setProperty(javax.xml.XMLConstants.ACCESS_EXTERNAL_DTD, "all");
      String entity = "<?xml version=\"1.0\"?><!DOCTYPE r [<!ENTITY e SYSTEM \"" + file.toURI() + "\">]><r>&e;</r>";
      assertStaxRefuses(factory, entity);
      String parameter = "<?xml version=\"1.0\"?><!DOCTYPE r [<!ENTITY % p SYSTEM \"" + localUrl() + "\">%p;]><r/>";
      assertStaxRefuses(factory, parameter);
      assertNoConnection();
   }

   public void testStaxStillParsesAnInternalEntity() throws Exception
   {
      String xml = "<?xml version=\"1.0\"?><!DOCTYPE r [<!ENTITY e \"inside\">]><r>&e;</r>";
      XMLEventReader reader = jdkFactory().createXMLEventReader(stream(xml));
      StringBuilder text = new StringBuilder();
      while (reader.hasNext())
      {
         XMLEvent event = reader.nextEvent();
         if (event.isCharacters())
         {
            text.append(event.asCharacters().getData());
         }
      }
      assertEquals("inside", text.toString());
   }

   public void testDomRefusesAnyDoctype() throws Exception
   {
      DocumentBuilder builder = SafeXmlFactories.newDocumentBuilderFactory().newDocumentBuilder();
      String xml = "<?xml version=\"1.0\"?><!DOCTYPE r [<!ENTITY % p SYSTEM \"" + localUrl() + "\">%p;]><r/>";
      try
      {
         builder.parse(stream(xml));
         fail("A document declaring a DOCTYPE must be refused");
      }
      catch (SAXParseException e)
      {
         assertTrue(e.getMessage(), e.getMessage().contains("DOCTYPE"));
      }
      assertNoConnection();
   }

   public void testDomStillParsesADocumentWithoutDoctype() throws Exception
   {
      Document document =
         SafeXmlFactories.newDocumentBuilderFactory().newDocumentBuilder().parse(stream("<a:r xmlns:a=\"urn:a\">v</a:r>"));
      assertEquals("urn:a", document.getDocumentElement().getNamespaceURI());
      assertEquals("v", document.getDocumentElement().getTextContent());
   }

   public void testDomSourceEntityProviderAnswersBadRequestToADoctype() throws Exception
   {
      String xml = "<?xml version=\"1.0\"?><!DOCTYPE r [<!ENTITY e SYSTEM \"" + file.toURI() + "\">]><r>&e;</r>";
      try
      {
         new DOMSourceEntityProvider().readFrom(DOMSource.class, null, null, MediaType.APPLICATION_XML_TYPE, null,
            stream(xml));
         fail("A document declaring a DOCTYPE must be refused");
      }
      catch (WebApplicationException e)
      {
         assertEquals(400, e.getResponse().getStatus());
      }
   }

   public void testDomSourceEntityProviderAnswersBadRequestToAMalformedBody() throws Exception
   {
      try
      {
         new DOMSourceEntityProvider().readFrom(DOMSource.class, null, null, MediaType.APPLICATION_XML_TYPE, null,
            stream("<r><a></r>"));
         fail("A malformed body must be refused");
      }
      catch (WebApplicationException e)
      {
         assertEquals(400, e.getResponse().getStatus());
      }
   }

   public void testDomSourceEntityProviderReadsAnEmptyBodyAsNull() throws Exception
   {
      assertNull(new DOMSourceEntityProvider().readFrom(DOMSource.class, null, null, MediaType.APPLICATION_XML_TYPE,
         null, stream("")));
   }

   public void testStaxFactorySettings() throws Exception
   {
      XMLInputFactory factory = jdkFactory();
      assertSame(SafeXmlFactories.REFUSING_RESOLVER, factory.getXMLResolver());
      assertEquals("", factory.getProperty(javax.xml.XMLConstants.ACCESS_EXTERNAL_DTD));
   }

   public void testDomFactorySettings() throws Exception
   {
      javax.xml.parsers.DocumentBuilderFactory factory = SafeXmlFactories.newDocumentBuilderFactory();
      assertTrue(factory.isNamespaceAware());
      assertTrue(factory.getFeature("http://apache.org/xml/features/disallow-doctype-decl"));
      assertTrue(factory.getFeature(javax.xml.XMLConstants.FEATURE_SECURE_PROCESSING));
      assertFalse(factory.isXIncludeAware());
      assertFalse(factory.isExpandEntityReferences());
   }

   private void assertStaxRefuses(String xml)
   {
      assertStaxRefuses(jdkFactory(), xml);
   }

   private void assertStaxRefuses(XMLInputFactory factory, String xml)
   {
      try
      {
         XMLEventReader reader = factory.createXMLEventReader(stream(xml));
         StringBuilder text = new StringBuilder();
         while (reader.hasNext())
         {
            XMLEvent event = reader.nextEvent();
            if (event.isCharacters())
            {
               text.append(event.asCharacters().getData());
            }
         }
         fail("The document must be refused, it was read as: " + text);
      }
      catch (XMLStreamException e)
      {
         // refused, as expected
      }
   }

   private void assertNoConnection() throws InterruptedException
   {
      Thread.sleep(300);
      assertEquals("The parser must not call any host", 0, connections.get());
   }

   private XMLInputFactory jdkFactory()
   {
      return SafeXmlFactories.restrict(XMLInputFactory.newDefaultFactory());
   }

   private String localUrl()
   {
      return "http://127.0.0.1:" + server.getLocalPort() + "/";
   }

   private static InputStream stream(String xml)
   {
      return new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8));
   }
}
