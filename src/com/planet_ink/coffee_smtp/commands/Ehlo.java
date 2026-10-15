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
		final boolean authAllowed=(state.getConnection() instanceof SSLSocket);
		return new SMTPReply("250-"+state.domainName()+" Ok."+SMTPState.CR
			  +"250-8BITMIME"+SMTPState.CR
			  +"250-CHUNKING"+SMTPState.CR
			  +"250-SIZE "+state.getMaxMsgSize()+SMTPState.CR
			  +((tlsAvailable)?"250-STARTTLS"+SMTPState.CR:"")
			  +((authAllowed)?"250-AUTH LOGIN PLAIN"+SMTPState.CR:"")
			  +"250-HELP"+SMTPState.CR
			  +"250-ONEX"+SMTPState.CR
			  +"250-PIPELINING"+SMTPState.CR
			  +"250 DSN"+SMTPState.CR, false);
	}
}
