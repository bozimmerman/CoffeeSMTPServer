package com.planet_ink.coffee_smtp.commands;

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
import javax.net.ssl.SSLSocket;

import com.planet_ink.coffee_smtp.smtp.SMTPReply;
import com.planet_ink.coffee_smtp.smtp.SMTPState;

/**
 * Handles the ESMTP EHLO command: records the client's
 * announced domain, unless the client has already announced
 * one, and returns the servers extended capabilities list,
 * including STARTTLS only when the server was configured
 * with a keystore.
 *
 * @author Bo Zimmerman
 */
public class Ehlo extends Command
{
	public Ehlo()
	{
		super("EHLO");
	}

	@Override
	public SMTPReply execute(final SMTPState state, final String parms)
	{
		if((state.getDomain()!=null)&&(parms.trim().length()==0))
			return new SMTPReply("503 "+state.localHostName()+" Duplicate HELO/EHLO"+SMTPState.CR, false);
		else
		if(parms.trim().length()==0)
			return new SMTPReply("501 EHLO requires domain address"+SMTPState.CR, false);
		state.setDomain(parms);
		final boolean tlsAvailable=(state.getSSLContext()!=null);
		final boolean tlsActive=(state.getConnection() instanceof SSLSocket);
		return new SMTPReply("250-"+state.domainName()+" Ok."+SMTPState.CR
			  +"250-8BITMIME"+SMTPState.CR
			  +"250-SMTPUTF8"+SMTPState.CR
			  +"250-CHUNKING"+SMTPState.CR
			  +"250-SIZE "+state.getMaxMsgSize()+SMTPState.CR
			  +((tlsAvailable)?"250-STARTTLS"+SMTPState.CR:"")
			  +((tlsActive)?"250-REQUIRETLS"+SMTPState.CR:"")
			  +((tlsActive)?"250-AUTH LOGIN PLAIN"+SMTPState.CR:"")
			  +"250-HELP"+SMTPState.CR
			  +"250-ONEX"+SMTPState.CR
			  +"250-PIPELINING"+SMTPState.CR
			  +"250 DSN"+SMTPState.CR, false);
	}

	@Override
	public String getHelp()
	{
		return "214-EHLO"+SMTPState.CR+
				"214-    Introduce yourself, and request extended SMTP mode."+SMTPState.CR+
				"214-Possible replies include:"+SMTPState.CR+
				"214-    SEND            Send as mail                    [RFC821]"+SMTPState.CR+
				"214-    SOML            Send as mail or terminal        [RFC821]"+SMTPState.CR+
				"214-    SAML            Send as mail and terminal       [RFC821]"+SMTPState.CR+
				"214-    EXPN            Expand the mailing list         [RFC821]"+SMTPState.CR+
				"214-    HELP            Supply helpful information      [RFC821]"+SMTPState.CR+
				"214-    TURN            Turn the operation around       [RFC821]"+SMTPState.CR+
				"214-    8BITMIME        Use 8-bit data                  [RFC1652]"+SMTPState.CR+
				"214-    SIZE            Message size declaration        [RFC1870]"+SMTPState.CR+
				"214-    VERB            Verbose                         [Allman]"+SMTPState.CR+
				"214-    ONEX            One message transaction only    [Allman]"+SMTPState.CR+
				"214-    CHUNKING        Chunking                        [RFC1830]"+SMTPState.CR+
				"214-    BINARYMIME      Binary MIME                     [RFC1830]"+SMTPState.CR+
				"214-    PIPELINING      Command Pipelining              [RFC1854]"+SMTPState.CR+
				"214-    DSN             Delivery Status Notification    [RFC1891]"+SMTPState.CR+
				"214-    ETRN            Remote Message Queue Starting   [RFC1985]"+SMTPState.CR+
				"214-    XUSR            Initial (user) submission       [Allman]"+SMTPState.CR+
				"214 End of HELP info"+SMTPState.CR;
	}
}
