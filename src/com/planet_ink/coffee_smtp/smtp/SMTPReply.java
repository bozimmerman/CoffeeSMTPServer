package com.planet_ink.coffee_smtp.smtp;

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
 * The reply a command returns to the session loop.
 *
 * @author Bo Zimmerman
 */
public class SMTPReply
{
	private final String	reply;
	private final boolean	closeSession;

	/**
	 * Constructs a reply line with an optional session close flag.
	 *
	 * @param reply the raw full SMTP reply line(s), or null
	 * @param closeSession true to close the session after any non-null reply
	 */
	public SMTPReply(final String reply, final boolean closeSession)
	{
		this.reply=reply;
		this.closeSession=closeSession;
	}

	/**
	 * Returns the exact reply lines to send, with line breaks.
	 *
	 * @return the reply lines to queue and send, or null
	 */
	public String getReply()
	{
		return reply;
	}

	/**
	 * Returns true when the session should close after this reply.
	 *
	 * @return true to have the session loop close the connection
	 */
	public boolean isCloseSession()
	{
		return closeSession;
	}
}
