package com.planet_ink.coffee_smtp.backend;

import java.io.*;

import com.planet_ink.coffee_common.logging.Log;
import com.planet_ink.coffee_smtp.interfaces.MailMessage;
import com.planet_ink.coffee_smtp.interfaces.MailPart;
import com.planet_ink.coffee_smtp.interfaces.MailStore;
import com.planet_ink.coffee_smtp.util.SMTPUtil;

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
 * The default MailStore implementation for the stand-alone
 * CoffeeSMTPServer.  It stores each mail box as a single
 * flat file -- a unique mbox style file per mailbox -- in the
 * directory given by the given mailboxes path.
 *
 * @author Bo Zimmerman
 */
public class FileMailStore implements MailStore
{
	private final String			rootPath;
	private final String			domain;
	private final File				rootDir;

	/**
	 * Construct the default file mail store for the given
	 * mailboxes directory and local domain.
	 *
	 * @param mailboxesPath the path of the mailboxes directory or ""
	 * @param localDomain the domain this server delivers mail for or ""
	 * @throws IOException if the mailboxes directory can not be ready
	 */
	public FileMailStore(final String mailboxesPath, final String localDomain) throws IOException
	{
		this.rootPath=(mailboxesPath.length()>0)?mailboxesPath:"mailboxes";
		this.domain=(localDomain==null)?"":localDomain.toLowerCase();
		this.rootDir=new File(rootPath);
		if(!rootDir.exists())
		{
			if(!rootDir.mkdirs())
				throw new IOException("Unable to create mailboxes directory: "+rootPath);
		}
		else
		if(!rootDir.isDirectory())
		{
			throw new IOException("The MAILBOXES conf entry does not point to a directory: "+rootPath);
		}
	}

	/**
	 * Returns the local mailbox name for the given
	 * full email address, or null if the mailbox name is
	 * not filesystem safe.
	 *
	 * @param addr the email address, such as tom@example.com
	 * @return the mailbox name, or null
	 */
	private String getBoxName(final String addr)
	{
		final int x=addr.lastIndexOf('@');
		if(x<=0)
			return null;
		final String local=addr.substring(0,x).trim();
		final StringBuilder box=new StringBuilder("");
		for(int i=0;i<local.length();i++)
		{
			final char c=local.charAt(i);
			if((Character.isLetterOrDigit(c))
			||((c=='_')||(c=='-')||(c=='.')||(c==' ')))
				box.append(Character.toLowerCase(c));
			else
				return null;
		}
		if(box.length()==0)
			return null;
		return box.toString();
	}

	/**
	 * Counts the number of messages in the given mailbox file.
	 *
	 * @param boxFile the mailbox file to inspect
	 * @return the number of messages stored
	 */
	private int countMsgs(final File boxFile)
	{
		int msgs=0;
		BufferedReader r=null;
		try
		{
			r = new BufferedReader(new InputStreamReader(new FileInputStream(boxFile)));
			String line=null;
			boolean lineStart=true;
			while((line=r.readLine())!=null)
			{
				if(lineStart && line.startsWith("From "))
					msgs++;
				lineStart=line.length()==0;
			}
		}
		catch(final Exception e)
		{
		}
		finally
		{
			if(r!=null)
				try { r.close(); } catch(final Exception e){}
		}
		return msgs;
	}

	@Override
	public String checkSender(final String sender)
	{
		// a generic server accepts mail from anyone
		// wanting to deliver mail here, including
		// the null sender, since this is not a relay.
		return null;
	}

	@Override
	public String checkRecipient(final String recipient, final String sender)
	{
		final String addr=recipient.trim();
		final int x=addr.lastIndexOf('@');
		final String addrDomain=addr.substring(x+1).trim().toLowerCase();
		if((domain.length()>0)&&(!addrDomain.equals(domain)))
			return "553 Requested action not taken: User is not local.";
		final String boxName=getBoxName(addr);
		if(boxName==null)
			return "553 Requested action not taken: User is not local.";
		return null;
	}

	@Override
	public int messageCount(final String recipient)
	{
		final String boxName=getBoxName((recipient==null)?"":recipient.trim());
		if(boxName==null)
			return 0;
		return countMsgs(new File(rootDir,boxName+".mbox"));
	}

	@Override
	public String authorize(final String user, final String password)
	{
		return null;
	}

	@Override
	public String deliver(final String from, final String to, final String rawMessage, final MailMessage message, final String receivedHeader)
	{
		final String boxName=getBoxName((to==null)?"":to.trim());
		if(boxName==null)
			return "451 Requested action not taken: local error in processing.";

		String body=null;
		boolean isHtml=false;
		for(final MailPart part : message.getParts())
		{
			if((!"text/plain".equals(part.getContentType()))
			&&(!"text/html".equals(part.getContentType())))
				return "552 Message includes attachments, which are not stored here.";
			if(body==null)
			{
				isHtml="text/html".equals(part.getContentType());
				body=part.getContent();
			}
			else
			if(isHtml&&("text/plain".equals(part.getContentType())))
			{
				isHtml=false;
				body=part.getContent();
			}
		}

		final File boxFile=new File(rootDir,boxName+".mbox");
		final String content;
		final StringBuilder str=new StringBuilder("");
		str.append("From ").append(((from==null)?"":from.replace(' ','_'))).append(" ").append(SMTPUtil.smtpDateNow()).append("\r\n");
		if(receivedHeader!=null)
			str.append(receivedHeader.trim()).append("\r\n");
		if((from!=null)&&(from.length()>0))
			str.append("From: "+from+"\r\n");
		str.append("To: "+to+"\r\n");
		str.append("Subject: "+((message.getSubject()==null)?"":message.getSubject())+"\r\n");
		if(isHtml)
			str.append("Content-Type: text/html\r\n");
		else
			str.append("Content-Type: text/plain\r\n");
		str.append("Date: "+SMTPUtil.smtpDateNow()+"\r\n");
		str.append("\r\n");
		if(body!=null)
		{
			// normalize line-ends, and escape "From " lines, mbox style
			String bodyLine=body;
			bodyLine=bodyLine.replace("\r\n","\n");
			bodyLine=bodyLine.replace("\n\r","\n");
			bodyLine=bodyLine.replace("\r","\n");
			final String[] lines=bodyLine.split("\n");
			for(final String line : lines)
			{
				if(line.startsWith("From "))
					str.append(">");
				str.append(line).append("\r\n");
			}
		}
		str.append("\r\n");
		content=str.toString();
		synchronized(this)
		{
			PrintWriter out=null;
			try
			{
				out=new PrintWriter(new BufferedWriter(new OutputStreamWriter(new FileOutputStream(boxFile,true),"ISO-8859-1")));
				out.write(content);
				out.flush();
				return null;
			}
			catch(final Exception e)
			{
				Log.errOut("FileMailStore","Failed to deliver to "+boxName+": "+e.getMessage());
				return "451 Requested action not taken: local error in processing.";
			}
			finally
			{
				if(out!=null)
					out.close();
			}
		}
	}
}
