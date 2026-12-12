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
import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.util.Vector;

import javax.net.ssl.SSLSocket;

import com.planet_ink.coffee_smtp.commands.Command.DataTerminator;
import com.planet_ink.coffee_smtp.interfaces.MailMessage;
import com.planet_ink.coffee_smtp.smtp.MailMessageImpl;
import com.planet_ink.coffee_smtp.smtp.SMTPReply;
import com.planet_ink.coffee_smtp.smtp.SMTPReqProcessor;
import com.planet_ink.coffee_smtp.smtp.SMTPState;
import com.planet_ink.coffee_smtp.util.SMTPUtil;

/**
 * Handles the DATA command, and its terminator: a valid
 * DATA merely collects the message from that point on, per
 * RFC 821 sec 4.5.2, until a "." line.  
 *
 * @author Bo Zimmerman
 */
public class Data extends Command implements DataTerminator
{
	public Data()
	{
		super("DATA");
	}

	private final static String cr=SMTPState.CR;

	@Override
	public SMTPReply execute(final SMTPState state, final String parms)
	{
		// RFC 3030 4.2: DATA is illegal after BDAT chunks
		if(state.isBDATMode())
			return new SMTPReply("503 Bad sequence of commands."+cr, false);
		if(state.getFrom()==null)
			return new SMTPReply("503 Need MAIL command"+cr, false);
		else
		if(state.getRecipients()==null)
			return new SMTPReply("503 Need RCPT (recipient)"+cr, false);
		state.setDataMode(true);
		return new SMTPReply("354 Enter mail, end with \".\" on a line by itself"+cr, false);
	}

	/**
	 * Extracts a file attachment filename from the given
	 * content type or content disposition header line,
	 * from its filename= or name= parameter, if any.
	 *
	 * @param line the RFC 822 header line to scan
	 * @return the filename value, or null
	 */
	protected static String parseHeaderFilename(final String line)
	{
		final String sLower=line.toLowerCase();
		int x=sLower.indexOf("filename=");
		if(x<0)
			x=sLower.indexOf("name=");
		if(x<0)
			return null;
		String s=line.substring(x);
		final int y=s.indexOf('=');
		s=s.substring(y+1).trim();
		if(s.startsWith("\""))
		{
			final int z=s.indexOf('"',1);
			if(z>0)
				return s.substring(1,z).trim();
			return s.substring(1).trim();
		}
		final int z=s.indexOf(';');
		if(z>0)
			s=s.substring(0,z);
		return s.trim();
	}

	@Override
	public SMTPReply endOfData(final SMTPState state)
	{
		state.setDataMode(false);
		boolean translateEqualSigns=false;
		String reply;

		if(state.getData().length()>=state.getMaxMsgSize())
		{
			reply="552 Message exceeds size limit."+cr;
			return new SMTPReply(reply, false);
		}
		else
		{
			reply="250 Message accepted for delivery."+cr;
			state.sentOneMsg();
			boolean startBuffering=false;
			String subject=null;
			final MailMessage message=new MailMessageImpl();
			StringBuilder finalData=new StringBuilder("");
			String boundry=null;
			String partType="text/plain";
			String partEncoding=null;
			String partFilename=null;

			// -1=waitForHeaderDone,
			// 0=waitForFirstHeaderDone,
			// 1=waitForBoundry,
			// 2=waitForContentTypeConfirmation
			int boundryState=-1;
			try
			{
				BufferedReader lineR=new BufferedReader(new StringReader(state.getData().toString()));
				while(true)
				{
					String s2=lineR.readLine();
					if(s2==null)
						break;
					String s2u=s2.toUpperCase();
					if(state.isDebug())
						state.debugOut("Header State="+boundryState+", "+s2);

					if((startBuffering)&&(boundry!=null)&&(s2.indexOf(boundry)>=0))
					{
						if(state.isDebug())
							state.debugOut("Multipart boundary "+boundry+" completed: part "+partType+"("+(partFilename==null?"":partFilename)+")"+":"+finalData.length());
						if(finalData.length()>0)
							message.addPart(new MailMessageImpl.MailPartImpl(partType,partEncoding,partFilename,finalData.toString()));
						finalData=new StringBuilder("");
						partType="text/plain";
						partEncoding=null;
						partFilename=null;
						boundryState=-1;
						startBuffering=false;
						continue;
					}
					else
					if(startBuffering)
					{
						boolean nextAppended=false;
						if(translateEqualSigns)
						{
							if(s2.indexOf('=')>=0)
							{
								final StringBuffer newStr=new StringBuffer(s2);
								for(int c1=0;c1<newStr.length()-2;c1++)
								{
									if(newStr.charAt(c1)=='=')
									{
										if(("0123456789ABCDEF".indexOf(Character.toUpperCase(newStr.charAt(c1+1)))>=0)
										&&("0123456789ABCDEF".indexOf(Character.toUpperCase(newStr.charAt(c1+2)))>=0))
										{
											final int x=(16*("0123456789ABCDEF".indexOf(Character.toUpperCase(newStr.charAt(c1+1)))))
													 +"0123456789ABCDEF".indexOf(Character.toUpperCase(newStr.charAt(c1+2)));
											newStr.replace(c1,c1+3,""+((char)x));
										}
									}
								}
								s2=newStr.toString();
							}
							if(s2!=null)
							{
								if(s2.endsWith("="))
								{
									nextAppended=true;
									s2=s2.substring(0,s2.length()-1);
								}
								else
								if(s2.endsWith("=<BR>"))
								{
									nextAppended=true;
									s2=s2.substring(0,s2.length()-5);
								}
							}
						}
						if(nextAppended)
							finalData.append(s2);
						else
							finalData.append(s2+cr);
					}
					else
					if((s2.length()==0)&&(boundryState<0))
						startBuffering=true;
					else
					if((s2.length()==0)&&(boundryState==0))
						boundryState=1;
					else
					if(boundryState==1)
					{
						if(state.isDebug())
							state.debugOut("Boundary "+boundry+" spotted -- state is now 2.");
						if(s2.indexOf(boundry)>=0)
							boundryState=2;
						continue;
					}
					else
					if((s2u.startsWith("SUBJECT: "))&&(boundryState<2))
					{
						subject=s2.substring(9).trim();
						if(state.isDebug())
							state.debugOut("Subject="+subject);
					}
					else
					if((s2u.startsWith("CONTENT-TRANSFER-ENCODING: "))
					||(s2u.startsWith("CONTENT TRANSFER ENCODING: ")))
					{
						partEncoding=s2.substring(27).trim();
						if(s2u.substring(27).trim().startsWith("QUOTED-PRINTABLE")
						 ||s2u.substring(27).trim().startsWith("QUOTED PRINTABLE"))
							translateEqualSigns=true;
						else
							translateEqualSigns=false;
						if(state.isDebug())
							state.debugOut("Transfer Equal Sign="+translateEqualSigns);
					}
					else
					if((s2u.startsWith("CONTENT-DISPOSITION: "))
					||(s2u.startsWith("CONTENT DISPOSITION: ")))
					{
						partFilename=parseHeaderFilename(s2);
						if(state.isDebug())
							state.debugOut("Disposition File="+partFilename);
					}
					else
					if((s2u.startsWith("CONTENT TYPE: ")||s2u.startsWith("CONTENT-TYPE: ")))
					{
						if((boundryState<0)&&(s2u.substring(14).trim().startsWith("MULTIPART/")))
						{
							String contentType=s2.substring(14).trim();
							int y=s2u.indexOf(';');
							if(y>=0)
								contentType=s2.substring(14,y).trim();
							int x=s2u.indexOf("BOUNDARY=");
							for(int z=0;(z<5)&&(x<0);z++)
							{
								s2=lineR.readLine();
								if(s2==null)
									break;
								s2u=s2.toUpperCase();
								x=s2u.indexOf("BOUNDARY=");
							}
							if(x<0)
							{
								return new SMTPReply("552 Message content type '"+contentType+"' not accepted without boundry."+cr, false);
							}
							if(s2!=null)
							{
								boundry=s2.substring(x+9).trim();
								y=s2.indexOf(';');
								if(y>=0)
									s2=s2.substring(0,y).trim();
								if(boundry.startsWith("\"")&&boundry.endsWith("\""))
									boundry=boundry.substring(1,boundry.length()-1).trim();
								boundryState=0;
							}
						}
						else
						{
							partType=s2.substring(14).trim().toLowerCase();
							final int y=partType.indexOf(';');
							if(y>=0)
								partType=partType.substring(0,y).trim();
							if(boundryState==2)
								boundryState=-1;
						}
					}
				}
			}
			catch(final IOException e)
			{
			}

			if(reply.startsWith("250"))
			{
				if((finalData.length()==0)&&(!startBuffering)&&(message.getParts().size()==0))
					finalData=new StringBuilder(state.getData().toString());

				if((finalData.length()>0)&&(message.getParts().size()==0))
					message.addPart(new MailMessageImpl.MailPartImpl(partType,partEncoding,partFilename,finalData.toString()));
				message.setSubject(subject);

				final String rawMessage=state.getData().toString();
				final String heloName=(state.getDomain()!=null)?state.getDomain():"unknown";
				final String protocolValue=(!state.isSMTPUTF8())?null
											:("UTF8SMTP"
											+((state.getConnection() instanceof SSLSocket)?"S":"")
											+((state.isAuthorized())?"A":""));
				final String receivedHeader="Received: from "+heloName+" (["+SMTPReqProcessor.getSocketAddress(state.getConnection())+"])"+cr+
											"\tby "+state.domainName()+" ("+state.getServerVersion()+")"
											+((protocolValue!=null)?(" with "+protocolValue):"")+";"+cr+
											"\t"+SMTPUtil.smtpDateNow();
				String customSuccessResp=null;
				final Vector<String> to=state.getRecipients();
				for(int i=0;i<to.size();i++)
				{
					final String toAddr=to.elementAt(i);
					final String notify=((state.getRecipientsNotify()!=null)&&(state.getRecipientsNotify().size()>i))?state.getRecipientsNotify().elementAt(i):null;
					final String orcpt=((state.getRecipientsOrcpt()!=null)&&(state.getRecipientsOrcpt().size()>i))?state.getRecipientsOrcpt().elementAt(i):null;
					final String resp=state.normalizeResponse(state.getStore().deliverDSN(state.getFrom(),toAddr,rawMessage,message,receivedHeader,notify,orcpt,state.getRet(),state.getEnvid()),
										"deliver response for "+toAddr,
										"451 Requested action not taken: local error in processing.");
					if(state.isDebug())
						state.debugOut("Delivering to: "+toAddr+"/"+message.getParts()+" -> "+((resp==null)?"default":resp));
					if(resp==null)
						continue;
					if(resp.startsWith("2"))
					{
						if(customSuccessResp==null)
							customSuccessResp=resp;
					}
					else
					{
						reply=resp;
						break;
					}
				}
				if((customSuccessResp!=null)&&(reply.startsWith("2")))
					reply=customSuccessResp;
				state.resetDSN();
				state.clearData();
			}
		}
		return new SMTPReply(reply, false);
	}

	@Override
	public String getHelp()
	{
		return "214-DATA"+SMTPState.CR+
				"214-    Following text is collected as the message."+SMTPState.CR+
				"214-    End with a single dot."+SMTPState.CR+
				"214 End of HELP info"+SMTPState.CR;
	}
}
