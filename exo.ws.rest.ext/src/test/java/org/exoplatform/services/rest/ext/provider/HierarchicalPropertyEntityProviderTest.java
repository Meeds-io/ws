/*
 * This file is part of the Meeds project (https://meeds.io/).
 * Copyright (C) 2020 Meeds Association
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
package org.exoplatform.services.rest.ext.provider;

import junit.framework.TestCase;

import org.exoplatform.common.util.HierarchicalProperty;
import org.exoplatform.services.rest.ext.provider.HierarchicalPropertyEntityProvider;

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

public class HierarchicalPropertyEntityProviderTest extends TestCase
{
   public void testRequestBodyXMLParsing() throws Exception
   {
      String s = "\n<root>\n   <l1>\n\t<l2>hel\nlo</l2>\n  </l1>  \n</root>\n";
      for (String factory : new String[]{WOODSTOX, JDK})
      {
         assertEquals(factory, "hel\nlo", read(factory, s).getChild(0).getChild(0).getValue());
      }
   }

   /**
    * A text value holding an escaped character is read whole, on both StAX
    * providers.
    */
   public void testTextWithAnEscapedCharacterIsReadWhole() throws Exception
   {
      for (String factory : new String[]{WOODSTOX, JDK})
      {
         assertEquals(factory, "one&two", read(factory, "<r><a>one&amp;two</a></r>").getChild(0).getValue());
      }
   }

   /**
    * An empty body reads as null, on both StAX providers.
    */
   public void testEmptyBodyIsNull() throws Exception
   {
      assertNull("Woodstox", read(WOODSTOX, ""));
      assertNull("JDK", read(JDK, ""));
   }

   private static final String WOODSTOX = "com.ctc.wstx.stax.WstxInputFactory";

   private static final String JDK = "com.sun.xml.internal.stream.XMLInputFactoryImpl";

   /**
    * A body referring to an external entity is refused with a 400, on both StAX
    * providers: Woodstox wraps the parse error in a RuntimeException, the JDK's
    * filtered reader ends the event loop early.
    */
   public void testBodyWithAnExternalEntityIsRefused() throws Exception
   {
      File file = File.createTempFile("entity", ".txt");
      try
      {
         Files.writeString(file.toPath(), "file-content");
         String body = "<?xml version=\"1.0\"?><!DOCTYPE r [<!ENTITY e SYSTEM \"" + file.toURI()
            + "\">]><r><a>&e;</a><b/></r>";
         assertBadRequest(WOODSTOX, body);
         assertBadRequest(JDK, body);
      }
      finally
      {
         Files.deleteIfExists(file.toPath());
      }
   }

   /**
    * A well-formed body is read on both StAX providers.
    */
   public void testWellFormedBodyIsReadOnBothProviders() throws Exception
   {
      String body = "<?xml version=\"1.0\"?><r><a>inside</a></r>";
      for (String factory : new String[]{WOODSTOX, JDK})
      {
         HierarchicalProperty hp = read(factory, body);
         assertNotNull(factory, hp);
         assertEquals(factory, "inside", hp.getChild(0).getValue());
      }
   }

   /**
    * A body declaring an internal entity is refused with a 400, on both StAX
    * providers.
    */
   public void testBodyWithAnInternalEntityIsRefused() throws Exception
   {
      String body = "<?xml version=\"1.0\"?><!DOCTYPE r [<!ENTITY e \"inside\">]><r><a>&e;</a></r>";
      assertBadRequest(WOODSTOX, body);
      assertBadRequest(JDK, body);
   }

   /**
    * A body whose parse error comes after the root element is refused with a 400,
    * on both StAX providers.
    */
   public void testBodyWithAnErrorAfterTheRootIsRefused() throws Exception
   {
      String body = "<r><a>x</a></r><x/>";
      assertBadRequest(WOODSTOX, body);
      assertBadRequest(JDK, body);
   }

   /**
    * A body declaring an external parameter entity is read without its DTD and
    * no connection is opened, on both StAX providers.
    */
   public void testBodyWithAnExternalParameterEntityOpensNoConnection() throws Exception
   {
      AtomicInteger connections = new AtomicInteger();
      try (ServerSocket server = new ServerSocket(0))
      {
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
                  // keep listening until the server socket is closed
               }
               catch (IOException e)
               {
                  return;
               }
            }
         });
         listener.setDaemon(true);
         listener.start();
         String body = "<?xml version=\"1.0\"?><!DOCTYPE r [<!ENTITY % p SYSTEM \"http://127.0.0.1:"
            + server.getLocalPort() + "/\">%p;]><r><a/></r>";
         for (String factory : new String[]{WOODSTOX, JDK})
         {
            HierarchicalProperty hp = read(factory, body);
            assertEquals(factory, "a", hp.getChild(0).getName().getLocalPart());
         }
         Thread.sleep(300);
         assertEquals("No connection must be opened", 0, connections.get());
      }
   }

   private void assertBadRequest(String factoryClass, String body) throws Exception
   {
      try
      {
         read(factoryClass, body);
         fail(factoryClass + ": the body must be refused");
      }
      catch (WebApplicationException e)
      {
         assertEquals(factoryClass, 400, e.getResponse().getStatus());
      }
   }

   /**
    * Reads the body with the given StAX provider, which
    * {@link javax.xml.stream.XMLInputFactory#newInstance()} takes from the
    * system property.
    */
   private HierarchicalProperty read(String factoryClass, String body) throws Exception
   {
      try (AutoCloseable restore = useFactory(factoryClass);
            InputStream stream = new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8)))
      {
         assertEquals(factoryClass, javax.xml.stream.XMLInputFactory.newInstance().getClass().getName());
         return new HierarchicalPropertyEntityProvider().readFrom(HierarchicalProperty.class, null, null, null, null,
            stream);
      }
   }

   /**
    * Sets the StAX provider system property, restored on close.
    */
   private static AutoCloseable useFactory(String factoryClass)
   {
      String property = javax.xml.stream.XMLInputFactory.class.getName();
      String previous = System.getProperty(property);
      System.setProperty(property, factoryClass);
      return () -> {
         if (previous == null)
            System.clearProperty(property);
         else
            System.setProperty(property, previous);
      };
   }
}
