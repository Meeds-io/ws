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

import java.io.CharConversionException;
import java.io.InputStream;
import java.io.UnsupportedEncodingException;

import javax.ws.rs.WebApplicationException;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.parsers.SAXParserFactory;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLResolver;
import javax.xml.stream.XMLStreamException;
import javax.xml.transform.sax.SAXSource;

import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;

/**
 * XML parser factories for request bodies: a body comes from the client, so a
 * reference it makes to an external DTD or an external entity is never
 * resolved.
 * <p>
 * StAX: DTDs are not supported, so a DOCTYPE is skipped without reading its
 * external subset or its parameter entities, and an entity reference, internal
 * or external, is refused as undeclared with an {@link XMLStreamException}
 * (Woodstox's filtered event reader wraps it in a {@link RuntimeException}).
 * As a second guard, should DTD support be enabled again, every external
 * resource goes through a resolver that throws, which the JDK's StAX and
 * Woodstox both consult for the external DTD subset and for external general
 * and parameter entities, and {@link XMLConstants#ACCESS_EXTERNAL_DTD} is
 * emptied where the implementation supports it (the JDK's; Woodstox rejects
 * the property). {@link XMLInputFactory#IS_SUPPORTING_EXTERNAL_ENTITIES} is
 * left alone: on the JDK, disabling it drops an external entity silently
 * instead of refusing the document.
 * <p>
 * DOM and SAX: a document that declares a DOCTYPE is refused, so no DTD or
 * entity is ever read. Only the feature names Xerces and the JDK both support are set: an
 * Apache Xerces on the classpath rejects the JAXP 1.5 access attributes.
 */
public final class SafeXmlFactories
{

   /**
    * The text of the response to a request body that cannot be read.
    */
   public static final String UNREADABLE_BODY = "The request body is not a readable XML document";

   private static final Log LOG = ExoLogger.getLogger("exo.ws.rest.core.SafeXmlFactories");

   /**
    * Resolver that refuses every external DTD and external entity.
    */
   public static final XMLResolver REFUSING_RESOLVER = (publicId, systemId, baseUri, namespace) -> {
      throw new XMLStreamException("External DTD or entity not allowed: " + systemId);
   };

   private static final String DISALLOW_DOCTYPE_FEATURE = "http://apache.org/xml/features/disallow-doctype-decl";

   private SafeXmlFactories()
   {
   }

   /**
    * @return a new {@link XMLInputFactory}, as the classpath provides it, that
    *         reads no DTD and refuses entity references
    */
   public static XMLInputFactory newXMLInputFactory()
   {
      return restrict(XMLInputFactory.newInstance());
   }

   /**
    * Configures the given StAX factory to read no DTD, external or internal, and
    * to refuse entity references.
    *
    * @param factory the factory to configure
    * @return the same factory
    */
   public static XMLInputFactory restrict(XMLInputFactory factory)
   {
      factory.setProperty(XMLInputFactory.SUPPORT_DTD, Boolean.FALSE);
      factory.setXMLResolver(REFUSING_RESOLVER);
      if (factory.isPropertySupported(XMLConstants.ACCESS_EXTERNAL_DTD))
      {
         factory.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
      }
      return factory;
   }

   /**
    * @return a new namespace-aware {@link DocumentBuilderFactory} that refuses
    *         a document declaring a DOCTYPE and resolves no external resource
    * @throws ParserConfigurationException if the implementation does not
    *           support refusing a DOCTYPE
    */
   public static DocumentBuilderFactory newDocumentBuilderFactory() throws ParserConfigurationException
   {
      DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
      factory.setNamespaceAware(true);
      factory.setFeature(DISALLOW_DOCTYPE_FEATURE, true);
      factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
      factory.setXIncludeAware(false);
      factory.setExpandEntityReferences(false);
      return factory;
   }

   /**
    * @return a new namespace-aware {@link SAXParserFactory} that refuses a
    *         document declaring a DOCTYPE and resolves no external resource
    * @throws ParserConfigurationException if the implementation does not
    *           support refusing a DOCTYPE
    * @throws SAXException if the implementation does not support refusing a
    *           DOCTYPE
    */
   public static SAXParserFactory newSAXParserFactory() throws ParserConfigurationException, SAXException
   {
      SAXParserFactory factory = SAXParserFactory.newInstance();
      factory.setNamespaceAware(true);
      factory.setFeature(DISALLOW_DOCTYPE_FEATURE, true);
      factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
      factory.setXIncludeAware(false);
      return factory;
   }

   /**
    * @param factory a factory from {@link #newSAXParserFactory()}
    * @param body the request body
    * @return a source that reads the body with a new reader of the factory
    * @throws ParserConfigurationException if the factory cannot create a parser
    * @throws SAXException if the factory cannot create a reader
    */
   public static SAXSource newSAXSource(SAXParserFactory factory, InputStream body)
      throws ParserConfigurationException, SAXException
   {
      return new SAXSource(factory.newSAXParser().getXMLReader(), new InputSource(body));
   }

   /**
    * @param cause why the request body cannot be read, logged at debug level
    *          only
    * @return a 400 whose text is {@link #UNREADABLE_BODY}, whatever the cause
    */
   public static WebApplicationException badRequest(Throwable cause)
   {
      if (LOG.isDebugEnabled())
      {
         LOG.debug(UNREADABLE_BODY, cause);
      }
      return new WebApplicationException(cause, Response.status(Response.Status.BAD_REQUEST)
         .entity(UNREADABLE_BODY)
         .type(MediaType.TEXT_PLAIN)
         .build());
   }

   /**
    * @param cause the cause of the failure to read a body, may be null
    * @return true when the body itself is the reason: not well formed, bytes or
    *         an encoding name that cannot be decoded, or, with no cause, an
    *         element JAXB does not expect
    */
   public static boolean isUnreadableBody(Throwable cause)
   {
      return cause == null || cause instanceof SAXParseException || cause instanceof CharConversionException
         || cause instanceof UnsupportedEncodingException;
   }
}
