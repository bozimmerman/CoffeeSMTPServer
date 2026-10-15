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

import com.planet_ink.coffee_smtp.smtp.SMTPReply;
import com.planet_ink.coffee_smtp.smtp.SMTPState;
import com.planet_ink.coffee_smtp.util.SMTPUtil;

/**
 * Handles the RFC 3030 BDAT command: the SMTP client sends the
 * message as one or more fixed-size binary chunks instead of a
 * "."-terminated DATA stream.  
 *
 * @author Bo Zimmerman
 */
public class Bdat extends Command
{
	public Bdat()
	{
		super("BDAT");
	}

	private final static String cr=SMTPState.CR;

	/**
	 * the maximum feasible chunk size, as an octet count
	 */
	private final static long maxChunkSize=2147483647L;

	/**
	 * parsed BDAT chunk parameters: the octet count and LAST flag
	 */
	private static class ChunkParms
	{
		public final long	size;
		public final boolean last;

		public ChunkParms(final long size, final boolean last)
		{
			this.size=size;
			this.last=last;
		}
	}

	/**
	 * Parses the BDAT parameters: a required chunk size, followed
	 * by an optional LAST flag.  Any digits-only size, within the
	 * RFC 3030 maximum, is valid.
	 *
	 * @param parms the parameters after the BDAT keyword
	 * @return the parsed parameters, or null if invalid
	 */
	private ChunkParms parseParms(final String parms)
	{
		final String[] toks=parms.trim().split("\\s+");
		if((toks.length==0)||(toks[0].length()==0)||(!SMTPUtil.isNumber(toks[0])))
			return null;
		final long size;
		try
		{
			size=Long.parseLong(toks[0]);
		}
		catch(final NumberFormatException e)
		{
			return null;
		}
		if(size>maxChunkSize)
			return null;
		if(toks.length==1)
			return new ChunkParms(size,false);
		else
		if((toks.length==2)&&(toks[1].equalsIgnoreCase("LAST")))
			return new ChunkParms(size,true);
		return null;
	}

	/**
	 * Reads exactly the given number of octets from the session
	 * reader, verbatim, without any line discipline (RFC 3030
	 * binary mode).  Blocks like the session's main read loop
	 * does, and shares its socket timeout behavior.
	 *
	 * @param state the session state
	 * @param n the number of octets to consume
	 * @param buf the buffer to append the octets to
	 * @return none on success; the exact 421 close-session reply on failure
	 */
	private SMTPReply readChunk(final SMTPState state, final long n, final StringBuilder buf)
	{
		final BufferedReader sin=state.getReader();
		for(long i=0;i<n;i++)
		{
			int ci;
			try
			{
				ci=sin.read();
			}
			catch(final IOException e)
			{
				return new SMTPReply("421 "+state.domainName()+" Error: failure reading BDAT chunk.", true);
			}
			if(ci<0)
				return new SMTPReply("421 "+state.domainName()+" Error: connection lost during BDAT chunk.", true);
			buf.append((char)ci);
		}
		return null;
	}

	@Override
	public SMTPReply execute(final SMTPState state, final String parms)
	{
		final ChunkParms chunk=parseParms(parms);
		if(chunk==null)
			return new SMTPReply("501 Syntax error in \""+parms+"\""+cr, false);
		if((state.getFrom()==null)||(state.getRecipients()==null))
		{
			// consume and discard the announced octets, so
			// the rest of the session stays in sync (RFC 3030 4.1)
			final StringBuilder discard=new StringBuilder("");
			final SMTPReply errResp=readChunk(state,chunk.size,discard);
			if(errResp!=null)
				return errResp;
			if(state.isDebug())
				state.debugOut("BDAT discarded "+chunk.size+" octets: no MAIL/RCPT yet.");
			return new SMTPReply("503 Bad sequence of commands."+cr, false);
		}
		final StringBuilder buf=new StringBuilder("");
		final SMTPReply errResp=readChunk(state,chunk.size,buf);
		if(errResp!=null)
			return errResp;
		state.appendDataChunk(buf.toString());
		state.setBDATMode(true);
		if(!chunk.last)
			return new SMTPReply("250 OK: "+chunk.size+" octets received."+cr, false);
		// the LAST chunk: the fully assembled message goes
		// through the same endOfData flow as DATA's "."
		final SMTPReply reply=Command.getDataTerminator().endOfData(state);
		// the transaction is committed: start fresh, unlike
		// the DATA command, which leaves its buffer in place
		state.resetTransaction();
		return reply;
	}
}
