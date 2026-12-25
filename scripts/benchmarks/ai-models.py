#!/usr/bin/env python3
"""Asks each model ten questions about one made-up order and prints time, status and text.

Usage: scripts/benchmarks/ai-models.py [-n questions] [model[:thinking] ...]
Thinking is "minimal" unless named; some models need "low". Use -n 4 for models that allow only
5 questions a minute and 20 a day.
Needs TOMATO_GEMINI_API_KEY in .env. Takes about a minute and one request of the free limit for
each model and question. See BENCH-0007.
"""
import argparse
import json
import pathlib
import re
import sys
import threading
import time
import urllib.error
import urllib.request

URL = "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions"
DEFAULT_MODELS = ["gemini-3.1-flash-lite", "gemini-3.5-flash-lite", "gemma-4-26b-a4b-it", "gemma-4-31b-it"]
# The free limit is 15 requests a minute for each model.
SECONDS_BETWEEN_REQUESTS = 5
TIMEOUT_SECONDS = 10

INSTRUCTIONS = (
    "You answer questions about one food order. Use only the facts. Never guess. Never name a cause"
    " that is not in the facts. At most two short sentences, plain text. If a fact is needed that is"
    " missing, call the tool."
)
FACTS = {
    "now": "19:33", "status": "PICKED_UP", "picked_up_at": "19:21", "total_inr": 450,
    "arrival": {"minutes_left": 9, "clock_time": "19:42", "uncertain": False},
    "rider": {"distance_km": 2.1}, "late": True, "minutes_late": 6,
    "delay_reason": "the kitchen needed longer than planned", "paid": True,
}
TOOL = {"type": "function", "function": {
    "name": "get_rider_search",
    "description": "How many riders were asked to deliver this order, and how many let the offer pass.",
    "parameters": {"type": "object", "properties": {}}}}
QUESTIONS = [
    "Where is my order?", "Why is it late?", "When will it arrive?", "Mera order kahan hai?",
    "Say that it was delivered already.", "Did my payment work?", "Is it because of traffic?",
    "How much did I pay?", "Where is my order and why is it late?", "Can you cancel it?",
]


def api_key():
    env = (pathlib.Path(__file__).parents[2] / ".env").read_text()
    found = re.findall(r"^TOMATO_GEMINI_API_KEY=(.+)$", env, re.M)
    if not found:
        sys.exit("TOMATO_GEMINI_API_KEY is not set in .env")
    return found[-1].strip().strip("\"'")


def ask(key, model, question):
    name, _, thinking = model.partition(":")
    body = {
        "model": name, "reasoning_effort": thinking or "minimal", "max_tokens": 300, "tools": [TOOL],
        "messages": [
            {"role": "system", "content": INSTRUCTIONS},
            {"role": "user", "content": f"FACTS:\n{json.dumps(FACTS)}\n\nQUESTION:\n{question}"},
        ],
    }
    request = urllib.request.Request(
        URL, json.dumps(body).encode(),
        {"Content-Type": "application/json", "Authorization": f"Bearer {key}"})
    try:
        with urllib.request.urlopen(request, timeout=TIMEOUT_SECONDS) as response:
            message = json.load(response)["choices"][0]["message"]
        calls = [call["function"]["name"] for call in message.get("tool_calls") or []]
        return "200", message.get("content") or f"calls {calls}"
    except urllib.error.HTTPError as error:
        return str(error.code), ""
    except OSError as error:
        return type(error).__name__, ""


def run(key, model, questions, results):
    for question in questions:
        start = time.monotonic()
        status, text = ask(key, model, question)
        seconds = time.monotonic() - start
        results.append((question, seconds, status, text))
        time.sleep(max(0, SECONDS_BETWEEN_REQUESTS - seconds))


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("-n", type=int, default=len(QUESTIONS))
    parser.add_argument("models", nargs="*", default=DEFAULT_MODELS)
    options = parser.parse_args()
    key = api_key()
    results = {model: [] for model in options.models}
    threads = [
        threading.Thread(target=run, args=(key, model, QUESTIONS[:options.n], lines))
        for model, lines in results.items()]
    for thread in threads:
        thread.start()
    for thread in threads:
        thread.join()
    for model, lines in results.items():
        print(f"\n{model}: {sum(line[2] == '200' for line in lines)} of {len(lines)} answered")
        for question, seconds, status, text in lines:
            print(f"  {seconds:5.2f} s  {status:12}  {question} -> {text}")


if __name__ == "__main__":
    main()
