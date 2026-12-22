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

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLResolver;
import javax.xml.stream.XMLStreamException;

/**
 * XML parser factories for request bodies: a body comes from the client, so a
 * reference it makes to an external DTD or an external entity is never
 * resolved (XXE).
 * <p>
 * StAX: every external resource goes through a resolver that throws, which the
 * JDK's StAX and Woodstox both consult for the external DTD subset and for
 * external general and parameter entities, so the document is refused with an
 * {@link XMLStreamException} (Woodstox's filtered event reader wraps it in a
 * {@link RuntimeException}). {@link XMLConstants#ACCESS_EXTERNAL_DTD} is also
 * emptied where the implementation supports it (the JDK's; Woodstox rejects the
 * property). {@link XMLInputFactory#IS_SUPPORTING_EXTERNAL_ENTITIES} is left
 * alone: on the JDK, disabling it drops an external entity silently instead of
 * refusing the document. An internal DTD subset and its internal entities are
 * still parsed.
 * <p>
 * DOM: a document that declares a DOCTYPE is refused, so no DTD or entity is
 * ever read. Only the feature names Xerces and the JDK both support are set: an
 * Apache Xerces on the classpath rejects the JAXP 1.5 access attributes.
 */
public final class SafeXmlFactories
{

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
    *         refuses external DTDs and external entities
    */
   public static XMLInputFactory newXMLInputFactory()
   {
      return restrict(XMLInputFactory.newInstance());
   }

   /**
    * Configures the given StAX factory to refuse external DTDs and external
    * entities.
    *
    * @param factory the factory to configure
    * @return the same factory
    */
   public static XMLInputFactory restrict(XMLInputFactory factory)
   {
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
}
