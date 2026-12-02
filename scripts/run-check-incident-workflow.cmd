@echo off
rem Runs the live check of the incident workflow rules in ServiceNow (writes one throwaway incident).
node "%~dp0check-incident-workflow.mjs" %*
