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
import java.lang.reflect.Type;
import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicInteger;

import javax.ws.rs.WebApplicationException;
import javax.ws.rs.core.MediaType;
import javax.xml.bind.JAXBContext;
import javax.xml.bind.JAXBElement;
import javax.xml.bind.annotation.XmlRootElement;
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

   /**
    * DTDs are not supported: an external parameter entity is never read, and
    * the document is read without its DTD.
    */
   public void testStaxIgnoresAnExternalParameterEntityAndCallsNoHost() throws Exception
   {
      String xml = "<?xml version=\"1.0\"?><!DOCTYPE r [<!ENTITY % p SYSTEM \"" + localUrl() + "\">%p;]><r>v</r>";
      assertEquals("v", staxText(xml));
      assertNoConnection();
   }

   /**
    * DTDs are not supported: an external DTD subset is never read, and the
    * document is read without it.
    */
   public void testStaxIgnoresAnExternalDtdSubsetAndCallsNoHost() throws Exception
   {
      String xml = "<?xml version=\"1.0\"?><!DOCTYPE r SYSTEM \"" + localUrl() + "\"><r>v</r>";
      assertEquals("v", staxText(xml));
      assertNoConnection();
   }

   /**
    * The resolver alone refuses: it guards a factory whose DTD support or
    * external access is enabled again. Both are reopened here to take them out.
    */
   public void testStaxResolverAloneRefusesAnExternalEntity() throws Exception
   {
      XMLInputFactory factory = jdkFactory();
      factory.setProperty(XMLInputFactory.SUPPORT_DTD, Boolean.TRUE);
      factory.setProperty(javax.xml.XMLConstants.ACCESS_EXTERNAL_DTD, "all");
      String entity = "<?xml version=\"1.0\"?><!DOCTYPE r [<!ENTITY e SYSTEM \"" + file.toURI() + "\">]><r>&e;</r>";
      assertStaxRefuses(factory, entity);
      String parameter = "<?xml version=\"1.0\"?><!DOCTYPE r [<!ENTITY % p SYSTEM \"" + localUrl() + "\">%p;]><r/>";
      assertStaxRefuses(factory, parameter);
      assertNoConnection();
   }

   public void testStaxRefusesAnInternalEntity() throws Exception
   {
      String xml = "<?xml version=\"1.0\"?><!DOCTYPE r [<!ENTITY e \"inside\">]><r>&e;</r>";
      assertStaxRefuses(xml);
   }

   public void testStaxStillParsesADocumentWithoutDoctype() throws Exception
   {
      assertEquals("one&two", staxText("<r>one&amp;two</r>"));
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

   public void testDomSourceEntityProviderAnswersBadRequestToAnUnknownEncodingName() throws Exception
   {
      assertBadRequest(() -> new DOMSourceEntityProvider().readFrom(DOMSource.class, null, null,
         MediaType.APPLICATION_XML_TYPE, null, stream("<?xml version=\"1.0\" encoding=\"no-such-encoding\"?><r/>")));
   }

   public void testDomSourceEntityProviderReadsAnEmptyBodyAsNull() throws Exception
   {
      assertNull(new DOMSourceEntityProvider().readFrom(DOMSource.class, null, null, MediaType.APPLICATION_XML_TYPE,
         null, stream("")));
   }

   public void testJaxbObjectEntityProviderReadsABody() throws Exception
   {
      Item item = (Item)readObject("<item><value>v</value></item>");
      assertEquals("v", item.value);
   }

   public void testJaxbObjectEntityProviderAnswersBadRequestToADoctype() throws Exception
   {
      assertBadRequest(() -> readObject(entityBody()));
      String parameter = "<?xml version=\"1.0\"?><!DOCTYPE item [<!ENTITY % p SYSTEM \"" + localUrl()
         + "\">%p;]><item/>";
      assertBadRequest(() -> readObject(parameter));
      assertNoConnection();
   }

   public void testJaxbObjectEntityProviderAnswersBadRequestToAMalformedBody() throws Exception
   {
      assertBadRequest(() -> readObject("<item><value>v</item>"));
   }

   public void testJaxbObjectEntityProviderAnswersBadRequestToBytesInvalidInTheEncoding() throws Exception
   {
      assertBadRequest(() -> readObject(invalidBytes()));
   }

   public void testJaxbObjectEntityProviderAnswersBadRequestToAnUnexpectedRoot() throws Exception
   {
      assertBadRequest(() -> readObject("<other><value>v</value></other>"));
   }

   public void testJaxbObjectEntityProviderAnswersBadRequestToAnUnknownEncodingName() throws Exception
   {
      assertBadRequest(() -> readObject("<?xml version=\"1.0\" encoding=\"no-such-encoding\"?><item/>"));
   }

   public void testJaxbObjectEntityProviderPassesOnAFaultOfTheBoundType() throws Exception
   {
      assertNotBadRequest(() -> readObject(Faulty.class, "<faulty/>"));
   }

   public void testJaxbObjectEntityProviderReadsAnEmptyBodyAsNull() throws Exception
   {
      assertNull(readObject(""));
   }

   public void testJaxbElementEntityProviderReadsABody() throws Exception
   {
      JAXBElement<?> element = readElement("<item><value>v</value></item>");
      assertEquals("v", ((Item)element.getValue()).value);
   }

   public void testJaxbElementEntityProviderAnswersBadRequestToADoctype() throws Exception
   {
      assertBadRequest(() -> readElement(entityBody()));
   }

   public void testJaxbElementEntityProviderAnswersBadRequestToAMalformedBody() throws Exception
   {
      assertBadRequest(() -> readElement("<item><value>v</item>"));
   }

   public void testJaxbElementEntityProviderAnswersBadRequestToBytesInvalidInTheEncoding() throws Exception
   {
      assertBadRequest(() -> readElement(invalidBytes()));
   }

   public void testJaxbElementEntityProviderPassesOnAFaultOfTheBoundType() throws Exception
   {
      assertNotBadRequest(() -> readElement("faultyElementType", "<faulty/>"));
   }

   public void testJaxbElementEntityProviderReadsAnEmptyBodyAsNull() throws Exception
   {
      assertNull(readElement(""));
   }

   public void testSaxFactorySettings() throws Exception
   {
      javax.xml.parsers.SAXParserFactory factory = SafeXmlFactories.newSAXParserFactory();
      assertTrue(factory.isNamespaceAware());
      assertTrue(factory.getFeature("http://apache.org/xml/features/disallow-doctype-decl"));
      assertTrue(factory.getFeature(javax.xml.XMLConstants.FEATURE_SECURE_PROCESSING));
      assertFalse(factory.isXIncludeAware());
   }

   public void testBadRequestCarriesAFixedText()
   {
      WebApplicationException e = SafeXmlFactories.badRequest(new SAXParseException("parser detail", null));
      assertEquals(400, e.getResponse().getStatus());
      assertEquals(SafeXmlFactories.UNREADABLE_BODY, e.getResponse().getEntity());
      assertEquals(MediaType.TEXT_PLAIN, String.valueOf(e.getResponse().getMetadata().getFirst("Content-Type")));
   }

   public void testStaxFactorySettings() throws Exception
   {
      XMLInputFactory factory = jdkFactory();
      assertSame(SafeXmlFactories.REFUSING_RESOLVER, factory.getXMLResolver());
      assertEquals(Boolean.FALSE, factory.getProperty(XMLInputFactory.SUPPORT_DTD));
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

   private String staxText(String xml) throws XMLStreamException
   {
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
      return text.toString();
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

   /**
    * A bound type for the JAXB readers.
    */
   @XmlRootElement(name = "item")
   public static class Item
   {
      public String value;
   }

   /**
    * A bound type whose construction fails, as a fault of the server.
    */
   @XmlRootElement(name = "faulty")
   public static class Faulty
   {
      public Faulty()
      {
         throw new IllegalStateException("construction fault");
      }
   }

   /**
    * A field whose generic type is the one the JAXB element reader expects.
    */
   JAXBElement<Item> elementType;

   /**
    * The same, for the faulty bound type.
    */
   JAXBElement<Faulty> faultyElementType;

   private interface Read
   {
      Object run() throws Exception;
   }

   private static byte[] invalidBytes()
   {
      byte[] head = "<item><value>".getBytes(StandardCharsets.UTF_8);
      byte[] tail = "</value></item>".getBytes(StandardCharsets.UTF_8);
      byte[] body = new byte[head.length + 2 + tail.length];
      System.arraycopy(head, 0, body, 0, head.length);
      body[head.length] = (byte)0xC3;
      body[head.length + 1] = (byte)0x28;
      System.arraycopy(tail, 0, body, head.length + 2, tail.length);
      return body;
   }

   private static void assertNotBadRequest(Read read)
   {
      try
      {
         fail("The read must fail, it gave: " + read.run());
      }
      catch (WebApplicationException e)
      {
         fail("A fault of the bound type is not a bad request: " + e.getResponse().getStatus());
      }
      catch (Exception e)
      {
         // passed on to the existing chain, as expected
      }
   }

   private String entityBody()
   {
      return "<?xml version=\"1.0\"?><!DOCTYPE item [<!ENTITY e SYSTEM \"" + file.toURI()
         + "\">]><item><value>&e;</value></item>";
   }

   private static void assertBadRequest(Read read) throws Exception
   {
      try
      {
         fail("The body must be refused, it was read as: " + read.run());
      }
      catch (WebApplicationException e)
      {
         assertEquals(400, e.getResponse().getStatus());
      }
   }

   private static Object readObject(String xml) throws Exception
   {
      return readObject(xml.getBytes(StandardCharsets.UTF_8));
   }

   private static Object readObject(byte[] xml) throws Exception
   {
      return readObject(Item.class, xml);
   }

   private static Object readObject(Class<?> bound, String xml) throws Exception
   {
      return readObject(bound, xml.getBytes(StandardCharsets.UTF_8));
   }

   private static Object readObject(Class<?> bound, byte[] xml) throws Exception
   {
      JAXBObjectEntityProvider provider = new JAXBObjectEntityProvider()
      {
         @Override
         protected JAXBContext getJAXBContext(Class<?> type, MediaType mediaType) throws javax.xml.bind.JAXBException
         {
            return JAXBContext.newInstance(type);
         }
      };
      @SuppressWarnings({"unchecked", "rawtypes"})
      Class<Object> type = (Class)bound;
      return provider.readFrom(type, bound, null, MediaType.APPLICATION_XML_TYPE, null,
         new ByteArrayInputStream(xml));
   }

   private JAXBElement<?> readElement(String xml) throws Exception
   {
      return readElement(xml.getBytes(StandardCharsets.UTF_8));
   }

   private JAXBElement<?> readElement(byte[] xml) throws Exception
   {
      return readElement("elementType", xml);
   }

   private JAXBElement<?> readElement(String field, String xml) throws Exception
   {
      return readElement(field, xml.getBytes(StandardCharsets.UTF_8));
   }

   private JAXBElement<?> readElement(String field, byte[] xml) throws Exception
   {
      JAXBElementEntityProvider provider = new JAXBElementEntityProvider()
      {
         @Override
         protected JAXBContext getJAXBContext(Class<?> type, MediaType mediaType) throws javax.xml.bind.JAXBException
         {
            return JAXBContext.newInstance(type);
         }
      };
      Type genericType = SafeXmlFactoriesTest.class.getDeclaredField(field).getGenericType();
      @SuppressWarnings({"unchecked", "rawtypes"})
      Class<JAXBElement<?>> type = (Class)JAXBElement.class;
      return provider.readFrom(type, genericType, null, MediaType.APPLICATION_XML_TYPE, null,
         new ByteArrayInputStream(xml));
   }
}
