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
package org.exoplatform.services.rest.impl.provider;

import org.exoplatform.services.rest.BaseTest;
import org.exoplatform.services.rest.impl.MultivaluedMapImpl;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import javax.ws.rs.core.HttpHeaders;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.MultivaluedMap;
import javax.ws.rs.ext.MessageBodyReader;
import javax.ws.rs.ext.MessageBodyWriter;

/**
 * @author <a href="mailto:andrew00x@gmail.com">Andrey Parfonov</a>
 * @version $Id: $
 */
public class JsonEntityProviderTest extends BaseTest
{

   private static final String DATA = "{\"name\":\"andrew\", \"password\":\"hello\"}";

   //private RequestHandler requestHandler;

   private MediaType mediaType;

   public void setUp() throws Exception
   {
      super.setUp();
      //requestHandler = (RequestHandler)container.getComponentInstanceOfType(RequestHandler.class);
      assertNotNull(requestHandler);
      mediaType = new MediaType("application", "json");
   }

   @SuppressWarnings("unchecked")
   public void testRead() throws Exception
   {
      MessageBodyReader reader = providers.getMessageBodyReader(Bean.class, null, null, mediaType);
      assertNotNull(reader);
      assertTrue(reader.isReadable(Bean.class, Bean.class, null, mediaType));
      byte[] data = DATA.getBytes("UTF-8");
      MultivaluedMap<String, String> h = new MultivaluedMapImpl();
      h.putSingle(HttpHeaders.CONTENT_LENGTH, "" + data.length);
      Bean bean = (Bean)reader.readFrom(Bean.class, Bean.class, null, mediaType, h, new ByteArrayInputStream(data));
      assertEquals("andrew", bean.getName());
      assertEquals("hello", bean.getPassword());
   }

   @SuppressWarnings("unchecked")
   public void testWrite() throws Exception
   {
      MessageBodyWriter writer = providers.getMessageBodyWriter(Bean.class, null, null, mediaType);
      assertNotNull(writer);
      assertTrue(writer.isWriteable(Bean.class, Bean.class, null, mediaType));
      Bean bean = new Bean();
      bean.setName("andrew");
      bean.setPassword("test");
      writer.writeTo(bean, Bean.class, Bean.class, null, mediaType, null, new ByteArrayOutputStream());
   }

   @SuppressWarnings("unchecked")
   public void testWriteIsBuffered() throws Exception
   {
      MessageBodyWriter writer = providers.getMessageBodyWriter(Bean.class, null, null, mediaType);
      Bean bean = new Bean();
      bean.setName(String.join("", Collections.nCopies(300000, "a")));
      final List<Integer> writes = new ArrayList<Integer>();
      ByteArrayOutputStream out = new ByteArrayOutputStream()
      {
         @Override
         public synchronized void write(int b)
         {
            writes.add(1);
            super.write(b);
         }

         @Override
         public synchronized void write(byte[] b, int off, int len)
         {
            writes.add(len);
            super.write(b, off, len);
         }
      };
      writer.writeTo(bean, Bean.class, Bean.class, null, mediaType, null, out);
      assertTrue(out.size() > 300000);
      assertTrue("Largest write: " + Collections.max(writes), Collections.max(writes) <= 65536);
      assertTrue("Number of writes: " + writes.size(), writes.size() <= 2 * out.size() / 65536 + 1);
   }

   //

   public static class Bean
   {
      private String name;

      private String password;

      public String getName()
      {
         return name;
      }

      public void setName(String name)
      {
         this.name = name;
      }

      public String getPassword()
      {
         return password;
      }

      public void setPassword(String password)
      {
         this.password = password;
      }

      public String toString()
      {
         return "name=" + name + "; password=" + password;
      }
   }

}
