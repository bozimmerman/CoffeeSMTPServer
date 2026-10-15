package com.planet_ink.coffee_smtp.smtp;

import java.util.ArrayList;
import java.util.List;
import com.planet_ink.coffee_smtp.interfaces.*;

/*
   Copyright 2026-2026 Bo Zimmerman

   Licensed under the Apache License, Version 2.0 (the "License");
   you may not use this file except in compliance with the License.
   You may obtain a copy of the License at

	   http://www.apache.org/licenses/LICENSE-2.0

   Unless required by applicable law or agreed to in writing, software
   distributed under the License is distributed on an "AS IS" BASIS,
   WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
   See the License for the specific language governing permissions and
   limitations under the License.
*/
/**
 * Parsed representation of an accepted SMTP DATA block.
 *
 * @author Bo Zimmerman
 */
public class MailMessageImpl implements MailMessage
{
	private String					subject;
	private final List<MailPart>	parts	= new ArrayList<MailPart>();

	/**
	 * Construct an empty parsed message
	 */
	public MailMessageImpl()
	{
	}

	/**
	 * Sets the subject line extracted from the message headers
	 *
	 * @param subject the extracted subject, or null if none
	 */
	public void setSubject(final String subject)
	{
		this.subject=subject;
	}

	/**
	 * The subject line extracted from the message headers
	 *
	 * @return the extracted subject, or null if none
	 */
	public String getSubject()
	{
		return subject;
	}

	/**
	 * Adds a parsed content part to this message
	 *
	 * @param part the part to add
	 * @return this, for chaining
	 */
	public MailMessage addPart(final MailPart part)
	{
		parts.add(part);
		return this;
	}

	/**
	 * The parsed content parts of the message, in the order
	 * they appeared.
	 *
	 * @return the parsed parts of the message
	 */
	public List<MailPart> getParts()
	{
		return parts;
	}

	/**
	 * One parsed content part of a message
	 *
	 * @author Bo Zimmerman
	 */
	public static class MailPartImpl implements MailPart
	{
		private final String	contentType;
		private final String	transferEncoding;
		private final String	fileName;
		private final String	content;

		/**
		 * Construct a parsed message part
		 *
		 * @param contentType the content type, such as text/plain
		 * @param transferEncoding the content-transfer-encoding or null
		 * @param fileName the attachment file name or null
		 * @param content the content of the part
		 */
		public MailPartImpl(final String contentType, final String transferEncoding, final String fileName, final String content)
		{
			this.contentType=contentType;
			this.transferEncoding=transferEncoding;
			this.fileName=fileName;
			this.content=content;
		}

		/**
		 * The content type, such as text/plain, lower-cased
		 * and without parameters, or null if not known
		 *
		 * @return the content type
		 */
		public String getContentType()
		{
			return contentType;
		}

		/**
		 * The content-transfer-encoding, possibly null;
		 * quoted-printable contents are already decoded, while
		 * anything else is in its encoded raw form
		 *
		 * @return the transfer encoding, or null
		 */
		public String getTransferEncoding()
		{
			return transferEncoding;
		}

		/**
		 * The attachment file name from the content-disposition
		 * header, possibly null
		 *
		 * @return the attachment file name, or null
		 */
		public String getFileName()
		{
			return fileName;
		}

		/**
		 * The content of the part
		 *
		 * @return the content of the part
		 */
		public String getContent()
		{
			return content;
		}

		@Override
		public String toString()
		{
			return contentType+"("+(content==null?0:content.length())+")";
		}
	}
}
