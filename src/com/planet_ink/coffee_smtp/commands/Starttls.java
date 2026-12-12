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
import java.io.IOException;
import java.net.Socket;

import javax.net.ssl.SSLSocket;

import com.planet_ink.coffee_common.logging.Log;
import com.planet_ink.coffee_smtp.smtp.SMTPReply;
import com.planet_ink.coffee_smtp.smtp.SMTPState;

/**
 * Handles the ESMTP STARTTLS command, the one command that
 * upgrades its own session: it sends the 220 reply itself,
 * before the TLS handshake, wraps the session socket in TLS
 * (server mode), replaces the state-owned streams so the
 * session loop reads and writes encrypted from that point
 * forward, and forgets ALL session state per RFC 3207.
 *
 * @author Bo Zimmerman
 */
public class Starttls extends Command
{
	public Starttls()
	{
		super("STARTTLS");
	}

	private final static String cr=SMTPState.CR;

	/**
	 * How long the peer gets to complete the TLS handshake.
	 */
	private final static int TLS_HANDSHAKE_TIMEOUT	= 30000;

	/**
	 * The read-poll interval the session loop expects on its socket.
	 */
	private final static int POLL_TIMEOUT			= 100;

	@Override
	public SMTPReply execute(final SMTPState state, final String parms)
	{
		final Socket sock=state.getConnection();
		if(sock instanceof SSLSocket)
			return new SMTPReply("503 TLS already active."+cr, false);
		if(state.getSSLContext()==null)
			return new SMTPReply("454 TLS not available due to local problem."+cr, false);
		try
		{
			// the 220 MUST reach the wire, and not sit in a
			// reply queue, before the TLS handshake begins
			state.getWriter().write("220 Ready to start TLS."+cr);
			state.getWriter().flush();
			final SSLSocket tlsSock=(SSLSocket)state.getSSLContext().getSocketFactory()
										.createSocket(sock,sock.getInetAddress().getHostAddress(),sock.getPort(),true);
			tlsSock.setUseClientMode(false);
			tlsSock.setSoTimeout(TLS_HANDSHAKE_TIMEOUT);
			tlsSock.startHandshake();
			tlsSock.setSoTimeout(POLL_TIMEOUT);
			state.setStreams(tlsSock);
			// per RFC 3207, all session state is forgotten
			state.resetAfterTLS();
			if(state.isDebug())
				state.debugOut("TLS started; session state reset.");
			return new SMTPReply(null, false);
		}
		catch(final IOException e)
		{
			Log.errOut(state.getLogName(),"TLS handshake failed: "+e.getMessage());
			return new SMTPReply(null, true);
		}
	}

	@Override
	public String getHelp()
	{
		return "214-STARTTLS"+cr+
				"214-    Begin a TLS negotiation, upgrading this session."+cr+
				"214-    Requires that the server have a keystore configured."+cr+
				"214 End of HELP info"+cr;
	}
}
