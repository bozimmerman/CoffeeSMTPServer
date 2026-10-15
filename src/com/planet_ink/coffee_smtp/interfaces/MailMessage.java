package com.planet_ink.coffee_smtp.interfaces;

import java.util.List;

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
public interface MailMessage
{
	/**
	 * Sets the subject line extracted from the message headers
	 *
	 * @param subject the extracted subject, or null if none
	 */
	public void setSubject(final String subject);

	/**
	 * The subject line extracted from the message headers
	 *
	 * @return the extracted subject, or null if none
	 */
	public String getSubject();

	/**
	 * Adds a parsed content part to this message
	 *
	 * @param part the part to add
	 * @return this, for chaining
	 */
	public MailMessage addPart(final MailPart part);

	/**
	 * The parsed content parts of the message, in the order
	 * they appeared.
	 *
	 * @return the parsed parts of the message
	 */
	public List<MailPart> getParts();
}
