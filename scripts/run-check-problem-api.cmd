@echo off
rem Runs the live check of the problem buttons in ServiceNow (writes throwaway records; see the header of check-problem-api.mjs).
node "%~dp0check-problem-api.mjs" %*
