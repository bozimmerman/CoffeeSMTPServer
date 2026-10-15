package com.planet_ink.coffee_smtp.interfaces;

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
 * One parsed content part of a message
 *
 * @author Bo Zimmerman
 */
public interface MailPart
{
	/**
	 * The content type, such as text/plain, lower-cased
	 * and without parameters, or null if not known
	 *
	 * @return the content type
	 */
	public String getContentType();

	/**
	 * The content-transfer-encoding, possibly null;
	 * quoted-printable contents are already decoded, while
	 * anything else is in its encoded raw form
	 *
	 * @return the transfer encoding, or null
	 */
	public String getTransferEncoding();

	/**
	 * The attachment file name from the content-disposition
	 * header, possibly null
	 *
	 * @return the attachment file name, or null
	 */
	public String getFileName();

	/**
	 * The content of the part
	 *
	 * @return the content of the part
	 */
	public String getContent();
}
