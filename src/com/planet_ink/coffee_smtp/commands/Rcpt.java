package com.planet_ink.coffee_smtp.commands;

import com.planet_ink.coffee_smtp.smtp.SMTPReply;
import com.planet_ink.coffee_smtp.smtp.SMTPState;
import com.planet_ink.coffee_smtp.util.SMTPUtil;

/**
 * Handles the RCPT command.
 *
 * @author Bo Zimmerman
 */
public class Rcpt extends Command
{
	public Rcpt()
	{
		super("RCPT");
	}

	private final static String cr=SMTPState.CR;

	@Override
	public SMTPReply execute(final SMTPState state, final String parms)
	{
		// RFC 3030 4.2: RCPT is illegal between BDAT chunks;
		// Bdat resets the transaction after LAST
		if(state.isBDATMode())
			return new SMTPReply("503 Bad sequence of commands."+cr, false);
		String reply=null;
		final int x=parms.indexOf(':');
		if(x<0)
			reply=("501 Syntax error in \""+parms+"\""+cr);
		else
		{
			final String to2=parms.substring(0,x).trim();
			if(!to2.equalsIgnoreCase("to"))
				reply=("500 Unrecognized command \""+getCommand()+"\""+cr);
			else
			{
				String parm=parms.substring(x+1).trim();
				String parmparms="";
				String rcptNotify=null;
				String rcptOrcpt=null;
				boolean error=false;
				if(parm.startsWith("<"))
				{
					final int y=parm.indexOf('>');
					if(y<0)
					{
						reply=("501 Syntax error in \""+parm+"\""+cr);
						error=true;
					}
					else
					{
						parmparms=parm.substring(y+1).trim();
						parm=parm.substring(1,y);
						if(parmparms.trim().length()>0)
						{
							for(final String s : parmparms.trim().split("\\s+"))
							{
								final String t=s.toUpperCase();
								if(t.startsWith("NOTIFY="))
								{
									final String notify=t.substring(7);
									if(notify.length()==0)
										return new SMTPReply("501 Syntax error in NOTIFY parameter."+cr, false);
									final String[] opts=notify.split(",");
									if((opts.length>1)&&(opts[0].equals("NEVER")))
										return new SMTPReply("501 Syntax error in NOTIFY parameter."+cr, false);
									for(final String opt : opts)
										if((!opt.equals("NEVER"))
										&&(!opt.equals("SUCCESS"))
										&&(!opt.equals("FAILURE"))
										&&(!opt.equals("DELAY")))
											return new SMTPReply("501 Syntax error in NOTIFY parameter."+cr, false);
									rcptNotify=String.join(",", opts);
								}
								else
								if(t.startsWith("ORCPT="))
								{
									final String orcpt=s.substring(6);
									final int sc=orcpt.indexOf(';');
									if((sc<1)||(sc==orcpt.length()-1))
										return new SMTPReply("501 Syntax error in ORCPT parameter."+cr, false);
									rcptOrcpt=orcpt;
								}
								else
								if(t.startsWith("SIZE="))
								{
									if(SMTPUtil.isNumber(s.substring(5)))
									{
										final int size=SMTPUtil.parseInt(s.substring(5),0);
										if(size>state.getMaxMsgSize())
											reply=("552 String exceeds size limit. But you were nice to tell me!"+cr);
									}
									// say nothing, see if that works
								}
							}
						}
					}
				}
				if(parm.length()==0)
				{
					reply=("501 Address required."+cr);
					error=true;
				}
				else
				if(parm.indexOf(' ')>=0)
				{
					reply=("501 Syntax error in \""+parm+"\""+cr);
					error=true;
				}
				else
				if(parm.indexOf('@')<0)
					reply=("550 "+parm+" user unknown."+cr);
				else
				if((!state.isSMTPUTF8())&&(!SMTPUtil.isASCII(parm)))
				{
					reply=("553 5.6.7 Non-ASCII address requires the SMTPUTF8 extension."+cr);
					error=true;
				}
				else
				if(!error)
				{
					final String rcptResp=state.normalizeResponse(state.getStore().checkRecipient(parm,state.getFrom()),
											"recipient "+parm,
											"553 Requested action not taken: local error in processing.");
					if((rcptResp==null)||(rcptResp.startsWith("2")))
					{
						if(rcptResp==null)
							reply=("250 OK "+parm+cr);
						else
							reply=(rcptResp+cr);
						final int maxMsgs=state.getMaxMsgs();
						if((maxMsgs>0)&&(state.getStore().messageCount(parm)>=maxMsgs))
						{
							if(state.isDebug())
								state.debugOut("Mailbox "+parm+" is full ("+maxMsgs+" msgs max)");
							reply=("452 Mailbox '"+parm+"' is full."+cr);
						}
						else
						{
							if(!((state.getRecipients()!=null)
								&&(state.getRecipients().contains(parm))))
								state.addRecipient(parm,rcptNotify,rcptOrcpt);
						}
					}
					else
					if(state.policyFailure())
						return new SMTPReply("421 Quit Fishing!"+cr, true);
					else
						reply=(rcptResp+cr);
				}
			}
		}
		return new SMTPReply(reply, false);
	}

	@Override
	public String getHelp()
	{
		return "214-RCPT TO: <recipient> [ <parameters> ]"+SMTPState.CR+
				"214-    Specifies the recipient.  Can be used any number of times."+SMTPState.CR+
				"214-    Parameters are ESMTP extensions.  See \"HELP DSN\" for details."+SMTPState.CR+
				"214 End of HELP info"+SMTPState.CR;
	}
}
