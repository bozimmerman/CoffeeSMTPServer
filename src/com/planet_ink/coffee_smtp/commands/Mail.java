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
import com.planet_ink.coffee_smtp.util.SMTPUtil;

/**
 * Handles the MAIL command.
 *
 * @author Bo Zimmerman
 */
public class Mail extends Command
{
	public Mail()
	{
		super("MAIL");
	}

	private final static String cr=SMTPState.CR;

	@Override
	public SMTPReply execute(final SMTPState state, final String parms)
	{
		// RFC 3030 4.2: MAIL is illegal between BDAT chunks;
		// Bdat resets the transaction after LAST
		if(state.isBDATMode())
			return new SMTPReply("503 Bad sequence of commands."+cr, false);
		if(state.isSSLRequired()&&(!(state.getConnection() instanceof SSLSocket)))
		{
			if(state.isDebug())
				state.debugOut("Mail refused: SSLREQUIRED is set, but the session is still plain.");
			if(state.getSSLContext()==null)
				return new SMTPReply("530 TLS is required."+cr, false);
			return new SMTPReply("530 Must issue a STARTTLS command first."+cr, false);
		}
		state.resetTransaction();
		final int x=parms.indexOf(':');
		if(x<0)
			return new SMTPReply("501 Syntax error in \""+parms+"\""+cr, false);
		final String to2=parms.substring(0,x).trim();
		if(!to2.equalsIgnoreCase("from"))
			return new SMTPReply("500 Unrecognized command \""+getCommand()+"\""+cr, false);
		String parm=parms.substring(x+1).trim();
		String parmparms="";
		if(parm.startsWith("<"))
		{
			final int y=parm.indexOf('>');
			if(y<0)
				return new SMTPReply("501 Syntax error in \""+parm+"\""+cr, false);
			parmparms=parm.substring(y+1).trim();
			parm=parm.substring(1,y);
		}
		else
		if(parm.indexOf(' ')>=0)
			return new SMTPReply("501 Syntax error in \""+parm+"\""+cr, false);
		boolean smtputf8=false;
		boolean requiretls=false;
		if(parmparms.trim().length()>0)
		{
			String retParm=null;
			String envidParm=null;
			for(final String t0 : parmparms.trim().split("\\s+"))
			{
				final String t=t0.toUpperCase();
				if(t.startsWith("RET="))
				{
					final String ret=t.substring(4);
					if(((ret.equals("FULL"))||(ret.equals("HDRS"))))
					{
						if(retParm!=null)
							return new SMTPReply("501 Duplicate RET parameter."+cr, false);
						retParm=ret;
					}
					else
						return new SMTPReply("501 Syntax error in RET parameter."+cr, false);
				}
				else
				if(t.startsWith("ENVID="))
				{
					final String envid=t0.substring(6);
					if(envid.length()==0)
						return new SMTPReply("501 Syntax error in ENVID parameter."+cr, false);
					if(envid.length()>100)
						return new SMTPReply("501 ENVID parameter too long."+cr, false);
					for(int c1=0;c1<envid.length();c1++)
						if((envid.charAt(c1)<33)||(envid.charAt(c1)>126))
							return new SMTPReply("501 Syntax error in ENVID parameter."+cr, false);
					if(envidParm!=null)
						return new SMTPReply("501 Duplicate ENVID parameter."+cr, false);
					envidParm=envid;
				}
				else
				if(t.startsWith("SIZE="))
				{
					if(SMTPUtil.isNumber(t0.substring(5)))
					{
						final int size=SMTPUtil.parseInt(t0.substring(5),0);
						if(size>state.getMaxMsgSize())
							return new SMTPReply("552 String exceeds size limit. But you were nice to tell me!"+cr, false);
					}
					else
						return new SMTPReply("501 Syntax error in SIZE parameter."+cr, false);
				}
				else
				if(t.equals("SMTPUTF8"))
					smtputf8=true;
				else
				if(t.equals("REQUIRETLS"))
				{
					if(requiretls)
						return new SMTPReply("501 Duplicate REQUIRETLS parameter."+cr, false);
					requiretls=true;
				}
				else
					return new SMTPReply("502 Parameters not supported... \""+parmparms+"\""+cr, false);
			}
			if(retParm!=null)
				state.setRet(retParm);
			if(envidParm!=null)
				state.setEnvid(envidParm);
		}
		if((requiretls)&&(!(state.getConnection() instanceof SSLSocket)))
			return new SMTPReply("550 5.7.30 REQUIRETLS support required: this session is not protected by TLS."+cr, false);
		if((!smtputf8)&&(!SMTPUtil.isASCII(parm)))
			return new SMTPReply("550 5.6.7 Non-ASCII address requires the SMTPUTF8 extension."+cr, false);
		state.setSMTPUTF8(smtputf8);
		state.setRequireTLS(requiretls);
		final String senderResp=state.normalizeResponse(state.getStore().checkSender(parm),
								"sender "+parm,
								"551 Requested action not taken: local error in processing.");
		if((senderResp==null)||(senderResp.startsWith("2")))
		{
			state.setFrom(parm);
			return new SMTPReply((senderResp==null)?("250 OK"+cr):(senderResp+cr), false);
		}
		else
		if(state.policyFailure())
			return new SMTPReply("421 Quit Fishing!"+cr, true);
		else
			return new SMTPReply(senderResp+cr, false);
	}

	@Override
	public String getHelp()
	{
		return "214-MAIL FROM: <sender> [ <parameters> ]"+SMTPState.CR+
				"214-    Specifies the sender.  Parameters are ESMTP extensions."+SMTPState.CR+
				"214-    See \"HELP DSN\" for details."+SMTPState.CR+
				"214 End of HELP info"+SMTPState.CR;
	}
}
