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
import java.util.Base64;

import javax.net.ssl.SSLSocket;

import com.planet_ink.coffee_smtp.commands.Command.AuthTerminator;
import com.planet_ink.coffee_smtp.smtp.SMTPReply;
import com.planet_ink.coffee_smtp.smtp.SMTPState;

/**
 * Handles the SMTP AUTH command per RFC 4954, with the
 * LOGIN and PLAIN mechanisms.
 *
 * @author Bo Zimmerman
 */
public class Auth extends Command implements AuthTerminator
{
	public Auth()
	{
		super("AUTH");
	}

	private final static String cr=SMTPState.CR;

	/**
	 * Ehlo prompt rounds for the LOGIN mechanism exchange
	 * base64-encoded prompt strings; this returns them
	 *
	 * @param prompt the prompt string, such as "Username:"
	 * @return the base64-encoded prompt for the wire
	 */
	protected static String b64(final String prompt)
	{
		return Base64.getEncoder().encodeToString(prompt.getBytes());
	}

	@Override
	public SMTPReply execute(final SMTPState state, final String parms)
	{
		if(!(state.getConnection() instanceof SSLSocket))
		{
			// session policy, not a store policy, so no strikes apply
			if(state.isDebug())
				state.debugOut("AUTH refused: the session is not TLS-upgraded.");
			return new SMTPReply("530 Must issue a STARTTLS command first."+cr, false);
		}
		if(state.isAuthorized())
			return new SMTPReply("503 Already authenticated."+cr, false);
		if(state.getFrom()!=null)
			return new SMTPReply("503 Not allowed during a mail transaction."+cr, false);
		final String mech;
		final String initial;
		final int x=parms.indexOf(' ');
		if(x<0)
		{
			mech=parms.trim().toUpperCase();
			initial="";
		}
		else
		{
			mech=parms.substring(0,x).trim().toUpperCase();
			initial=parms.substring(x+1).trim();
		}
		if(mech.length()==0)
			return new SMTPReply("501 Syntax error in \""+getCommand()+"\""+cr, false);
		state.clearAuthLines();
		if(mech.equals("PLAIN"))
		{
			if(initial.length()>0)
			{
				byte[] decoded;
				try
				{
					decoded=Base64.getDecoder().decode(initial);
				}
				catch(final IllegalArgumentException e)
				{
					return new SMTPReply("501 Syntax error in initial response."+cr, false);
				}
				final String[] parts=new String(decoded).split("\0",-1);
				if(parts.length<3)
					return new SMTPReply("501 Syntax error in initial response."+cr, false);
				return authorizeWith(state, parts[1], parts[2]);
			}
			// the empty PLAIN prompt
			state.setAuthMode(true);
			state.setAuthMech("PLAIN");
			state.setAuthStep(1);
			state.setAuthUser(null);
			return new SMTPReply("334 "+cr, false);
		}
		if(mech.equals("LOGIN"))
		{
			state.setAuthMode(true);
			state.setAuthMech("LOGIN");
			state.setAuthStep(1);
			state.setAuthUser(null);
			return new SMTPReply("334 "+b64("Username:")+cr, false);
		}
		return new SMTPReply("504 Unrecognized authentication type."+cr, false);
	}

	/**
	 * Consumes one collected client response line of an
	 * in-progress AUTH negotiation: the first LOGIN round
	 * records the user name and prompts for the password;
	 * the final round hands the credentials to the MailStore
	 * authorize hook, which decides the reply and, upon
	 * rejection, counts a policy strike.
	 *
	 * @param state the session state
	 * @return the response to send to the peer
	 */
	@Override
	public SMTPReply endOfAuth(final SMTPState state)
	{
		final String mech=state.getAuthMech();
		final int step=state.getAuthStep();
		if(state.getAuthLines().size()==0)
			return cancelAuth(state, new SMTPReply("501 Syntax error."+cr, false));
		final String line=state.getAuthLines().elementAt(0);
		state.clearAuthLines();
		if(line.equals("*"))
			return cancelAuth(state, new SMTPReply("501 Authentication cancelled."+cr, false));
		byte[] decoded;
		try
		{
			decoded=Base64.getDecoder().decode(line);
		}
		catch(final IllegalArgumentException e)
		{
			return cancelAuth(state, new SMTPReply("501 Syntax error."+cr, false));
		}
		if(mech.equals("LOGIN"))
		{
			if(step==1)
			{
				state.setAuthStep(2);
				state.setAuthUser(new String(decoded));
				return new SMTPReply("334 "+b64("Password:")+cr, false);
			}
			return authorizeWith(state, state.getAuthUser(), new String(decoded));
		}
		// PLAIN: authzid authcid passwd
		final String[] parts=new String(decoded).split("\0",-1);
		if((parts.length<3)||(step>1))
			return cancelAuth(state, new SMTPReply("501 Syntax error."+cr, false));
		return authorizeWith(state, parts[1], parts[2]);
	}

	/**
	 * Hands the given credentials to the MailStore authorize
	 * hook; the normalized response decides the reply to the
	 * peer and, upon rejection, counts a policy strike.
	 *
	 * @param state the session state
	 * @param user the user name submitted
	 * @param pass the password submitted
	 * @return the response to send to the peer
	 */
	public SMTPReply authorizeWith(final SMTPState state, final String user, final String pass)
	{
		state.setAuthMode(false);
		state.setAuthMech(null);
		state.setAuthStep(0);
		final String resp=state.normalizeResponse(state.getStore().authorize(user,pass),
								"authentication for user "+((user==null)?"":user),
								"535 Authentication credentials invalid.");
		if((resp==null)||(resp.startsWith("2")))
		{
			state.setAuthorized(true);
			state.setAuthorizedUser(user);
			if(state.isDebug())
				state.debugOut("AUTH accepted user "+((user==null)?"":user)+".");
			if(resp==null)
				return new SMTPReply("235 Authentication successful."+cr, false);
			return new SMTPReply(resp+cr, false);
		}
		if(state.isDebug())
			state.debugOut("AUTH rejected user "+((user==null)?"":user)+".");
		if(state.policyFailure())
			return new SMTPReply("421 Quit Fishing!"+cr, true);
		return new SMTPReply(resp+cr, false);
	}

	/**
	 * Clears down any in-progress AUTH negotiation and
	 * delivers the given reply: used for syntax, decode, and
	 * cancellation outcomes, none of which count as policy
	 * strikes.
	 *
	 * @param state the session state
	 * @param reply the reply to send
	 * @return the reply, unchanged
	 */
	public SMTPReply cancelAuth(final SMTPState state, final SMTPReply reply)
	{
		state.setAuthMode(false);
		state.setAuthMech(null);
		state.setAuthStep(0);
		state.clearAuthLines();
		return reply;
	}
}
