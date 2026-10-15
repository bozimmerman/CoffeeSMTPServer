package com.planet_ink.coffee_smtp.smtp;

import com.planet_ink.coffee_smtp.commands.Command;
import com.planet_ink.coffee_smtp.server.MailServer;

import com.planet_ink.coffee_common.logging.Log;
import com.planet_ink.coffee_smtp.util.SMTPUtil;

import java.net.*;
import java.util.*;
import java.io.*;

import java.util.concurrent.atomic.AtomicInteger;

/*
   Copyright 2005-2026 Bo Zimmerman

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
 * Handles a single connected SMTP session, in its entirety:
 * the socket and stream lifecycle, the reading and queueing
 * of command lines, timeout and total-runtime enforcement,
 * and the sending of replies.  The SMTP verbs themselves,
 * including the DATA message assembly and the STARTTLS
 * upgrade, are handled by the one-class-per-command
 * implementations in the com.planet_ink.coffee_smtp.commands
 * package, through the com.planet_ink.coffee_smtp.commands.
 * SMTPState that accumulates all per-session information.
 * All questions of who may send mail, who is a local recipient,
 * and where mail is stored, are answered only by the
 * com.planet_ink.coffee_smtp.interfaces.MailStore.
 *
 * @author Bo Zimmerman
 */
public class SMTPReqProcessor implements Runnable
{
	private final static long	IDLE_TIMEOUT	= 10000;

	private static volatile AtomicInteger instanceCnt = new AtomicInteger(0);

	private final Socket		sock;
	private final MailServer	server;
	private final String		runnableName;
	private boolean				debug			= false;

	public SMTPReqProcessor(final Socket a_sock, final MailServer a_Server)
	{
		sock = a_sock;
		server = a_Server;
		runnableName="SMTPrq"+(instanceCnt.addAndGet(1));
	}

	/**
	 * Returns the String version of the socket ip address,
	 * or the word 'unknown'.
	 *
	 * @param sock the socket to get the address from
	 * @return the word 'unknown' or the socket address
	 */
	public static final String getSocketAddress(final Socket sock)
	{
		String address="unknown";
		try
		{
			address=sock.getInetAddress().getHostAddress().trim();
		}
		catch(final Exception e)
		{
		}
		return address;
	}

	@Override
	public void run()
	{
		debug=server.isDebugging();
		final SMTPState state=new SMTPState(server,runnableName);
		try
		{
			sock.setSoTimeout(100);
			state.setStreams(sock);
			final PrintWriter sout=state.getWriter();
			final String initialMsg = "220 ESMTP "+server.domainName()+" "+MailServer.ServerVersionString+"; "+SMTPUtil.smtpDateNow();
			if(debug)
				Log.debugOut(runnableName,"Sent: "+initialMsg);
			sout.write(initialMsg+SMTPState.CR);
			sout.flush();
			boolean quitFlag=false;
			final LinkedList<String> cmdQueue=new LinkedList<String>();
			final LinkedList<byte[]> respQueue=new LinkedList<byte[]>();
			final long startRunTime=System.currentTimeMillis();
			final long maxRunTime=(60000L * server.getConfig().getRequestTimeoutMins());
			long timeSinceLastChar=System.currentTimeMillis();
			while(!quitFlag)
			{
				if((maxRunTime>0)&&(System.currentTimeMillis()-startRunTime>maxRunTime))
				{
					if(debug)
						Log.debugOut(runnableName,"Internal: generated total-timeout: "+state.getMsgsSent()+" msgs sent");
					respQueue.add(("421 Request took too long.  I'm outa here."+SMTPState.CR).getBytes());
					quitFlag=true;
				}
				char lastc=(char)-1;
				char c=(char)-1;
				final StringBuffer input=new StringBuffer("");
				BufferedReader sin=state.getReader();
				while(!quitFlag)
				{
					lastc=c;
					int ci;
					try
					{
						ci=sin.read();
					}
					catch(final java.net.SocketTimeoutException ioe)
					{
						// -2 marks a read timeout; EOF is ci<0,
						// and both are distinguishable from real bytes
						ci=-2;
					}
					if(ci==-2)
					{
						final long ellapsed = System.currentTimeMillis()-timeSinceLastChar;
						if(ellapsed > IDLE_TIMEOUT)
						{
							quitFlag=true;
							if(debug)
								Log.debugOut(runnableName,"Internal: generated timeout: "+state.getMsgsSent()+" msgs sent");
							break;
						}
						else
							break;
					}
					if(ci<0)
					{
						if(debug)
							Log.debugOut(runnableName,"Internal: EOF observed.");
						throw new IOException("reset by peer");
					}
					c=(char)ci;
					if(state.getConnection().isClosed())
					{
						if(debug)
							Log.debugOut(runnableName,"Internal: Noticed socket close.");
						quitFlag=true;
						break;
					}
					timeSinceLastChar=System.currentTimeMillis();
					if((lastc==SMTPState.CR.charAt(0))&&(c==SMTPState.CR.charAt(1)))
					{
						cmdQueue.add(input.substring(0,input.length()-1));
						input.setLength(0);
						break;
					}
					input.append(c);
					if(input.length()>server.getMaxMsgSize())
					{
						if(debug)
						{
							final StringBuilder str=new StringBuilder("");
							for(int i=0;i<10 && i<input.length();i++)
								str.append((int)input.charAt(i)).append(",");
							Log.debugOut(runnableName,"Internal: 552 String exceeds size limit ("+server.getMaxMsgSize()+"): "+str.toString());
						}
						state.getWriter().write("552 String exceeds size limit. You are very bad!"+SMTPState.CR);
						state.getWriter().flush();
						quitFlag=true;
						input.setLength(0);
					}
				}
				while(cmdQueue.size()>0)
				{
					final String s=cmdQueue.removeFirst();
					String parm="";
					final int cmdindex=s.indexOf(' ');
					String cmd=s.toUpperCase();
					if(cmdindex>0)
					{
						cmd=s.substring(0,cmdindex).toUpperCase();
						parm=s.substring(cmdindex+1);
					}
					if(debug)
						Log.debugOut(runnableName,"Input: "+cmd+" "+parm);

					final SMTPReply reply;
					if((state.isDataMode())&&(s.equals(".")))
					{
						if(debug)
							Log.debugOut(runnableName,"End of data reached.");
						reply=Command.getDataTerminator().endOfData(state);
					}
					else
					if(state.isDataMode())
					{
						state.appendDataLine(s);
						reply=null;
					}
					else
					if(state.isAuthMode())
					{
						// AUTH response lines are never logged; they
						// are base64 credentials, per RFC 4954
						state.appendAuthLine(s);
						reply=Command.getAuthTerminator().endOfAuth(state);
					}
					else
					{
						final Command command=Command.getCommand(cmd);
						reply=(command==null)?null:command.execute(state,parm);
					}
					if(reply!=null)
					{
						if(reply.getReply()!=null)
							respQueue.add(reply.getReply().getBytes());
						if(reply.isCloseSession())
							quitFlag=true;
					}
					if((cmdQueue.size()==0)&&(respQueue.size()>0))
					{
						// we should be looping through these .. why does ZD act so weird?!
						for(final byte[] resp : respQueue)
						{
							if(debug)
								Log.debugOut(runnableName,"Reply: "+new String(resp).replace(SMTPState.CR,"\\r\\n"));
							// must insert a blank line before message body
							state.getWriter().write(new String(resp));
							state.getWriter().flush();
						}
						respQueue.clear();
					}
				}
			}
		}
		catch (final java.net.SocketTimeoutException e2)
		{
			try
			{
				final PrintWriter sout=state.getWriter();
				if (sout != null)
				{
					sout.write("421 You're taking too long.  I'm outa here."+SMTPState.CR);
					sout.flush();
				}
			}
			catch(final Exception e)
			{
				Log.errOut(runnableName,"Exception2: " + e.getMessage() );
			}
		}
		catch (final java.net.SocketException e)
		{
			if((e != null)
			&&(e.getMessage() != null)
			&&(e.getMessage().toLowerCase().indexOf("connection reset")>=0))
			{
				//Log.debugOut(runnableName,"Exception: " + e.getMessage() );
			}
			else
			{
				final String errorMessage=e.getMessage();
				final StringBuilder msg = new StringBuilder(errorMessage==null?"EMPTY e.getMessage()":errorMessage);
				final StackTraceElement[] ts = e.getStackTrace();
				if(ts != null)
				{
					for(final StackTraceElement t : ts)
						msg.append(" ").append(t.getFileName()).append("(").append(t.getLineNumber()).append(")");
				}
				Log.errOut(runnableName,"Exception: " + msg.toString() );
			}
		}
		catch (final Exception e)
		{
			final String errorMessage=e.getMessage();
			final StringBuilder msg = new StringBuilder(errorMessage==null?"EMPTY e.getMessage()":errorMessage);
			final StackTraceElement[] ts = e.getStackTrace();
			if(ts != null)
			{
				for(final StackTraceElement t : ts)
					msg.append(" ").append(t.getFileName()).append("(").append(t.getLineNumber()).append(")");
			}
			Log.errOut(runnableName,"Exception: " + msg.toString() );
		}

		try
		{
			final PrintWriter sout=state.getWriter();
			if (sout != null)
			{
				sout.flush();
				sout.close();
			}
		}
		catch(final Exception e) {}

		try
		{
			final BufferedReader sin=state.getReader();
			if (sin != null)
			{
				sin.close();
			}
		}
		catch(final Exception e) {}

		try
		{
			final Socket closeSock=state.getConnection();
			if (closeSock != null)
			{
				closeSock.close();
			}
		}
		catch(final Exception e) {}
	}
}
